package com.onlyoffice.ocr;

/** 统一远端引擎写回原扫描行框前的单行校验。@author WangYunL */
final class OcrLineText {
    private static final int MAX_LINE_TEXT = 1000;

    private OcrLineText() {
    }

    static String read(String text) {
        String value = text.trim();
        if (value.length() > MAX_LINE_TEXT || value.codePoints().anyMatch(Character::isISOControl)
                || value.indexOf('\u2028') >= 0 || value.indexOf('\u2029') >= 0) {
            return "";
        }
        return value;
    }
}
