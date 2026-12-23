package com.onlyoffice.word.comparison;

import com.onlyoffice.word.xml.WordMarkPart;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 从已对照的 Word 表格中提取整张直接单元格文字，保留行列坐标。@author WangYunL */
final class WordTableExport {
    private static final int MAX_GRID_CELLS = 100000;
    private static final String COMPATIBILITY = "http://schemas.openxmlformats.org/markup-compatibility/2006";
    private static final String ALTERNATE_CONTENT = "AlternateContent";
    private static final String RUN = "r";

    private WordTableExport() {}

    static List<List<String>> rows(WordStructureLayout.Table table, List<ComparisonTableDetail.Region> cells) {
        int columns = checkGrid(table);
        List<List<String>> output = new ArrayList<>(table.rows.size());
        for (int row = 0; row < table.rows.size(); row++) {
            output.add(new ArrayList<>(Collections.nCopies(columns, "")));
        }
        for (ComparisonTableDetail.Region cell : cells) {
            output.get(cell.row).set(cell.column, cellText(cell));
        }
        return output;
    }

    static int checkGrid(WordStructureLayout.Table table) {
        int columns = table == null ? 0 : table.columns();
        if (columns == 0 || table.rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "该侧没有可导出的表格");
        }
        if ((long) table.rows.size() * columns > MAX_GRID_CELLS) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "表格网格超过 100000 个位置，无法导出");
        }
        return columns;
    }

    static String cellText(ComparisonTableDetail.Region cell) {
        List<String> paragraphs = new ArrayList<>();
        collect(cell.cell.element, paragraphs);
        return String.join("\n", paragraphs);
    }

    private static void collect(Element element, List<String> paragraphs) {
        switch (WordMarkPart.wordName(element)) {
            case "del":
            case "moveFrom":
            case "tbl":
            case "txbxContent":
                return;
            case "p":
                StringBuilder value = new StringBuilder();
                inline(element, value);
                paragraphs.add(value.toString());
                return;
            default:
                for (Node child = element.getFirstChild(); child != null; child = child.getNextSibling()) {
                    if (child instanceof Element) {
                        collect((Element) child, paragraphs);
                        if (firstAlternative(element)) {
                            break;
                        }
                    }
                }
        }
    }

    private static void inline(Element element, StringBuilder value) {
        String name = WordMarkPart.wordName(element);
        if (hidden(name)) {
            return;
        }
        boolean run = RUN.equals(name);
        for (Node child = element.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child instanceof Element) {
                String text = run ? WordMarkPart.childText(child) : null;
                if (text != null) {
                    value.append(text);
                } else {
                    inline((Element) child, value);
                }
                if (firstAlternative(element)) {
                    break;
                }
            }
        }
    }

    private static boolean hidden(String name) {
        switch (name) {
            case "del":
            case "moveFrom":
            case "txbxContent":
            case "tbl":
            case "pPr":
            case "rPr":
                return true;
            default:
                return false;
        }
    }

    private static boolean firstAlternative(Element element) {
        return COMPATIBILITY.equals(element.getNamespaceURI()) && ALTERNATE_CONTENT.equals(element.getLocalName());
    }
}
