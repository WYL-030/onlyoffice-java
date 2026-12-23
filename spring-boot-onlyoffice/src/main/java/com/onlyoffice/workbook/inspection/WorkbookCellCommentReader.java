package com.onlyoffice.workbook.inspection;

import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.apache.poi.openxml4j.opc.PackagePart;
import org.apache.poi.openxml4j.opc.PackageRelationship;
import org.apache.poi.ss.util.CellAddress;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.onlyoffice.workbook.xml.WorkbookRuleXml.child;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.children;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.text;
import static com.onlyoffice.workbook.xml.WorkbookXmlParts.internal;
import static com.onlyoffice.workbook.xml.WorkbookXmlParts.related;
import static com.onlyoffice.workbook.xml.WorkbookXmlParts.root;

/** 从 XLSX 包内读取传统备注、现代讨论和缓存中的人员显示名。@author WangYunL */
public final class WorkbookCellCommentReader {
    private static final String PERSON = "/person";
    private static final String LEGACY = "/comments";
    private static final String THREADED = "/threadedComment";
    private static final String UNKNOWN = "未署名";
    private static final String RUN = "r";
    private static final String TEXT = "t";
    private static final String PERSON_ELEMENT = "person";
    private static final String AUTHORS = "authors";
    private static final String AUTHOR = "author";
    private static final String COMMENT_LIST = "commentList";
    private static final String COMMENT = "comment";
    private static final Pattern PLACEHOLDER = Pattern.compile("tc\\s*=\\s*\\{?([0-9a-f-]{36})\\}?", Pattern.CASE_INSENSITIVE);
    private final Map<String, String> people;

    public WorkbookCellCommentReader(XSSFWorkbook workbook) throws IOException {
        people = people(workbook.getPackagePart());
    }

    public WorkbookCellComments read(XSSFSheet sheet) throws IOException {
        WorkbookCellComments output = new WorkbookCellComments();
        WorkbookThreadedComments discussions = new WorkbookThreadedComments(people);
        List<Element> legacy = new ArrayList<>();
        PackagePart owner = sheet.getPackagePart();
        try {
            for (PackageRelationship relation : owner.getRelationships()) {
                if (internal(relation, THREADED)) {
                    discussions.read(root(related(owner, relation)));
                }
                if (internal(relation, LEGACY)) {
                    legacy.add(root(related(owner, relation)));
                }
            }
        } catch (InvalidFormatException invalid) {
            // 损坏的可选批注关系不影响单元格和其它工作表对照。@author WangYunL
        }
        legacy.forEach(part -> readNotes(part, discussions, output));
        discussions.emit(output);
        return output;
    }

    private static Map<String, String> people(PackagePart book) throws IOException {
        Map<String, String> result = new LinkedHashMap<>();
        try {
            for (PackageRelationship relation : book.getRelationships()) {
                if (internal(relation, PERSON)) {
                    for (Element person : children(root(related(book, relation)), PERSON_ELEMENT)) {
                        String id = WorkbookThreadedComments.key(person.getAttribute("id"));
                        String display = person.getAttribute("displayName");
                        if (!id.isEmpty() && !display.isEmpty()) {
                            result.put(id, display);
                        }
                    }
                }
            }
        } catch (InvalidFormatException invalid) {
            // 无法解析人员关系时，照常对照已保存的正文和回复。@author WangYunL
        }
        return result;
    }

    private static void readNotes(Element part, WorkbookThreadedComments discussions, WorkbookCellComments output) {
        List<String> authors = new ArrayList<>();
        for (Element author : children(child(part, AUTHORS), AUTHOR)) {
            authors.add(text(author));
        }
        for (Element comment : children(child(part, COMMENT_LIST), COMMENT)) {
            CellAddress cell = WorkbookCellComments.address(comment.getAttribute("ref"));
            if (cell != null) {
                note(comment, cell, authors, discussions, output);
            }
        }
    }

    /** 带 tc 标识的兼容备注匹配到讨论时只提供定位，不重复展示其兼容文字。@author WangYunL */
    private static void note(Element note, CellAddress cell, List<String> authors, WorkbookThreadedComments discussions,
                             WorkbookCellComments output) {
        String author = author(note.getAttribute("authorId"), authors);
        Matcher marker = PLACEHOLDER.matcher(author);
        if (marker.find()) {
            if (discussions.legacyAnchor(WorkbookThreadedComments.key(marker.group(1)), cell)) {
                return;
            }
            author = "兼容备注";
        }
        output.note(cell, author, richText(child(note, "text")));
    }

    private static String author(String value, List<String> authors) {
        try {
            int index = Integer.parseInt(value);
            if (index >= 0 && index < authors.size()) {
                String label = authors.get(index);
                return label.isEmpty() ? UNKNOWN : label;
            }
        } catch (NumberFormatException invalid) {
            return UNKNOWN;
        }
        return UNKNOWN;
    }

    private static String richText(Element source) {
        StringBuilder value = new StringBuilder();
        if (source != null) {
            for (Node node = source.getFirstChild(); node != null; node = node.getNextSibling()) {
                if (TEXT.equals(node.getLocalName())) {
                    value.append(text(node));
                } else if (RUN.equals(node.getLocalName())) {
                    value.append(text(child(node, TEXT)));
                }
            }
        }
        return WorkbookCellComments.normalize(value.toString());
    }
}
