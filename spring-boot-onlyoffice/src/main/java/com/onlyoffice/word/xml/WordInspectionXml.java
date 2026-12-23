package com.onlyoffice.word.xml;

import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.util.XMLHelper;
import org.w3c.dom.Document;
import org.xml.sax.SAXException;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;

/** Word 大纲和正文统计共用的有界 XML 部件读取。@author WangYunL */
public final class WordInspectionXml {
    private static final int PART_BYTES = 8 * 1024 * 1024;
    private static final String DOCUMENT_ROOT = "document";
    private static final String STYLES = "word/styles.xml";

    private WordInspectionXml() {
    }

    public static Document body(ZipSecureFile zip) throws IOException {
        Document body = xml(zip, WordComparisonScope.BODY_PART);
        if (body == null || !DOCUMENT_ROOT.equals(WordMarkPart.wordName(body.getDocumentElement()))) {
            throw new IOException("Word 正文结构无效");
        }
        return body;
    }

    /** 按同一套样式继承规则识别大纲层级。@author WangYunL */
    public static WordFormattingStyles styles(ZipSecureFile zip) throws IOException {
        return new WordFormattingStyles(xml(zip, STYLES));
    }

    public static Document xml(ZipSecureFile zip, String name) throws IOException {
        ZipArchiveEntry entry = name == null ? null : zip.getEntry(name);
        if (entry == null) {
            return null;
        }
        long size = entry.getSize();
        if (size < 1 || size > PART_BYTES) {
            throw new IOException("Word XML 部件大小无效");
        }
        byte[] bytes = new byte[(int) size];
        try (DataInputStream input = new DataInputStream(zip.getInputStream(entry))) {
            input.readFully(bytes);
            if (input.read() != -1) {
                throw new IOException("Word XML 部件长度与目录不符");
            }
        }
        try {
            return XMLHelper.newDocumentBuilder().parse(new ByteArrayInputStream(bytes));
        } catch (SAXException failure) {
            throw new IOException("Word 大纲部件无法解析", failure);
        }
    }
}
