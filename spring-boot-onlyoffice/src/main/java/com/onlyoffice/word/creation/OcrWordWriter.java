package com.onlyoffice.word.creation;

import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/** 按原页号输出可编辑文字，逐项保留换行、制表符与字面内容。@author WangYunL */
final class OcrWordWriter {
    private static final int HEADING_SIZE = 14;
    private static final int HEADING_SPACING = 180;
    private OcrWordWriter() {
    }

    static void write(OcrWordRequest request, Path target) throws IOException {
        try (XWPFDocument word = new XWPFDocument(); OutputStream output = Files.newOutputStream(target)) {
            for (OcrWordRequest.Page page : request.pages) {
                if (request.pageHeadings) {
                    XWPFParagraph heading = word.createParagraph();
                    heading.setSpacingBefore(HEADING_SPACING);
                    XWPFRun title = heading.createRun();
                    title.setBold(true);
                    title.setFontSize(HEADING_SIZE);
                    // 多张图片保留文件名，PDF 继续按物理页号标记。@author WangYunL
                    String suffix = page.sourceName.isEmpty() ? " 页" : " 张 · " + page.sourceName;
                    title.setText("第 " + page.number + suffix);
                }
                writeText(word.createParagraph().createRun(), page.text);
            }
            word.write(output);
        }
    }

    private static void writeText(XWPFRun run, String text) {
        int start = 0;
        for (int index = 0; index < text.length(); index++) {
            char character = text.charAt(index);
            if (character != '\n' && character != '\t') {
                continue;
            }
            if (index > start) {
                run.setText(text.substring(start, index));
            }
            if (character == '\n') {
                run.addBreak();
            } else {
                run.addTab();
            }
            start = index + 1;
        }
        if (start < text.length()) {
            run.setText(text.substring(start));
        }
    }
}
