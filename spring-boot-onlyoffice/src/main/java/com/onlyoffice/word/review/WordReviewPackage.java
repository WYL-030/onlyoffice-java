package com.onlyoffice.word.review;

import com.onlyoffice.document.comparison.ComparisonDocxPackage;
import com.onlyoffice.word.xml.WordMarkPart;

import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.poi.openxml4j.util.ZipSecureFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.Set;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

/** 流式读取 DOCX 审阅标记，下载前使用相同规则验证生成的清稿。@author WangYunL */
public final class WordReviewPackage {
    private static final int MAX_PARTS = 2048;
    private static final long MAX_EXPANDED = 96L * 1024 * 1024;
    private static final Set<String> REVISIONS = new HashSet<>(Arrays.asList("ins", "del", "moveFrom", "moveTo",
        "rPrChange", "pPrChange", "sectPrChange", "tblPrChange", "tblPrExChange", "tblGridChange", "trPrChange", "tcPrChange",
        "numberingChange", "cellIns", "cellDel", "cellMerge", "customXmlInsRangeStart", "customXmlDelRangeStart",
        "customXmlMoveFromRangeStart", "customXmlMoveToRangeStart", "conflictIns", "conflictDel"));
    private static final Set<String> RESIDUAL = new HashSet<>(Arrays.asList("delText", "delInstrText", "moveFromRangeStart", "moveFromRangeEnd",
        "moveToRangeStart", "moveToRangeEnd", "customXmlInsRangeEnd", "customXmlDelRangeEnd", "customXmlMoveFromRangeEnd",
        "customXmlMoveToRangeEnd", "customXmlConflictInsRangeStart", "customXmlConflictInsRangeEnd",
        "customXmlConflictDelRangeStart", "customXmlConflictDelRangeEnd"));
    private static final String WORD_2010 = "http://schemas.microsoft.com/office/word/2010/wordml";
    private static final String BODY_PART = "word/document.xml";
    private static final String HEADER_PREFIX = "word/header";
    private static final String FOOTER_PREFIX = "word/footer";
    private static final String FOOTNOTE_PART = "word/footnotes.xml";
    private static final String ENDNOTE_PART = "word/endnotes.xml";
    private static final String ENABLED = "1";

    private WordReviewPackage() {
    }

    public static WordReviewSummary inspect(Path document) throws IOException {
        ComparisonDocxPackage.validate(document);
        WordReviewSummary summary = new WordReviewSummary();
        XMLInputFactory factory = XMLInputFactory.newFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        try (ZipSecureFile archive = new ZipSecureFile(document.toFile())) {
            Enumeration<ZipArchiveEntry> entries = archive.getEntries();
            int count = 0;
            long bytes = 0;
            Set<String> seen = new HashSet<>(64);
            while (entries.hasMoreElements()) {
                ZipArchiveEntry part = entries.nextElement();
                long size = part.getSize();
                if (++count > MAX_PARTS || size < 0 || size > MAX_EXPANDED - bytes || !seen.add(part.getName())) {
                    throw new IOException("DOCX 部件超过检查范围或包含重复路径");
                }
                bytes += size;
                if (part.getName().startsWith("word/") && part.getName().endsWith(".xml") && !part.isDirectory()) {
                    try (InputStream stream = archive.getInputStream(part)) {
                        readPart(factory, stream, part.getName(), summary);
                    }
                }
            }
        }
        return summary;
    }

    private static void readPart(XMLInputFactory factory, InputStream stream, String part, WordReviewSummary summary) throws IOException {
        String scope = location(part);
        boolean requiresBody = BODY_PART.equals(part);
        boolean body = false;
        try {
            XMLStreamReader xml = factory.createXMLStreamReader(stream);
            try {
                while (xml.hasNext()) {
                    int event = xml.next();
                    if (event == XMLStreamConstants.DTD) {
                        throw new IOException("DOCX 审阅部件含有不支持的文档类型声明");
                    }
                    if (event == XMLStreamConstants.START_ELEMENT && word(xml.getNamespaceURI())) {
                        body |= "body".equals(xml.getLocalName());
                        inspectTag(xml, scope, summary);
                    }
                }
            } finally {
                xml.close();
            }
            if (requiresBody && !body) {
                throw new IOException("DOCX 审阅部件缺少 Word 正文");
            }
        } catch (XMLStreamException invalid) {
            throw new IOException("DOCX 审阅部件无法读取", invalid);
        }
    }

    private static void inspectTag(XMLStreamReader xml, String location, WordReviewSummary summary) {
        String name = xml.getLocalName();
        if (REVISIONS.contains(name)) {
            summary.revisionMark(location);
        } else if (RESIDUAL.contains(name)) {
            summary.residualRevisionMarkup = true;
        } else {
            switch (name) {
                case "comment":
                    summary.comments++;
                    break;
                case "commentRangeStart":
                case "commentRangeEnd":
                case "commentReference":
                    summary.commentAnchors++;
                    break;
                case "trackRevisions":
                    summary.tracking |= on(xml.getAttributeValue(xml.getNamespaceURI(), "val"), true);
                    break;
                case "documentProtection":
                    summary.protectedReview |= on(xml.getAttributeValue(xml.getNamespaceURI(), "enforcement"), false);
                    break;
                default:
                    break;
            }
        }
    }

    private static boolean on(String value, boolean whenMissing) {
        return value == null ? whenMissing : ENABLED.equals(value) || "true".equals(value) || "on".equals(value);
    }

    private static boolean word(String namespace) {
        return WordMarkPart.WORD.equals(namespace) || WordMarkPart.STRICT_WORD.equals(namespace) || WORD_2010.equals(namespace);
    }

    private static String location(String part) {
        if (BODY_PART.equals(part)) {
            return "正文与表格";
        }
        if (part.startsWith(HEADER_PREFIX)) {
            return "页眉";
        }
        if (part.startsWith(FOOTER_PREFIX)) {
            return "页脚";
        }
        if (FOOTNOTE_PART.equals(part) || ENDNOTE_PART.equals(part)) {
            return "脚注与尾注";
        }
        return "其他部件";
    }
}
