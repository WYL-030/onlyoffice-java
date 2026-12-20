package com.onlyoffice.integration.documentserver;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFRun;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.regex.Pattern;

/** 用合成常规与加粗中文样本文字核对 Word 转 PDF 的字体可用性。@author WangYunL */
final class DocumentCjkProbe {
    private static final String LATIN_CONTROL = "OfficeFontProbe";
    private static final String BODY = "中文文档排版核验";
    private static final String BOLD = "复核报告编号测试";
    private static final Pattern WHITESPACE = Pattern.compile("[\\s\\p{Z}]+", Pattern.UNICODE_CHARACTER_CLASS);

    private DocumentCjkProbe() {
    }

    static byte[] word() throws IOException {
        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            doc.createParagraph().createRun().setText(LATIN_CONTROL);
            XWPFRun body = doc.createParagraph().createRun();
            body.setFontFamily("SimSun", XWPFRun.FontCharRange.eastAsia);
            body.setText(BODY);
            XWPFRun bold = doc.createParagraph().createRun();
            bold.setFontFamily("SimHei", XWPFRun.FontCharRange.eastAsia);
            bold.setBold(true);
            bold.setText(BOLD);
            doc.write(output);
            return output.toByteArray();
        }
    }

    /** 拉丁对照缺失时保留无法判定状态，避免把转换读回异常归因于中文字体。@author WangYunL */
    static String inspect(byte[] pdf) {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            PDFTextStripper reader = new PDFTextStripper();
            reader.setEndPage(1);
            String text = WHITESPACE.matcher(reader.getText(document)).replaceAll("");
            if (!text.contains(LATIN_CONTROL)) {
                return "unverified";
            }
            return text.contains(BODY) && text.contains(BOLD) ? "passed" : "missing_glyphs";
        } catch (IOException | RuntimeException failure) {
            return "unverified";
        }
    }
}
