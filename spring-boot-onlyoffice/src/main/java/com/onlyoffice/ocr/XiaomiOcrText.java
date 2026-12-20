package com.onlyoffice.ocr;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 保留小米 OCR 的文字，将整页表格标记转换为可复制的行列文本。@author WangYunL */
final class XiaomiOcrText {
    private static final Pattern TABLE_TOKEN = Pattern.compile("<(fcel|ecel|lcel|ucel|xcel|nl)>");

    private XiaomiOcrText() {
    }

    static String page(String text) {
        Matcher tokens = TABLE_TOKEN.matcher(text);
        StringBuilder result = new StringBuilder(text.length());
        int cursor = 0;
        int cells = 0;
        while (tokens.find()) {
            result.append(text, cursor, tokens.start());
            if ("nl".equals(tokens.group(1))) {
                result.append('\n');
                cells = 0;
            } else if (cells++ > 0) {
                result.append('\t');
            }
            cursor = tokens.end();
        }
        return result.append(text, cursor, text.length()).toString().trim();
    }

    /** 只有可放回单个文字行框的结果才交给可搜索 PDF 流程。@author WangYunL */
    static String line(String text) {
        return OcrLineText.read(text);
    }
}
