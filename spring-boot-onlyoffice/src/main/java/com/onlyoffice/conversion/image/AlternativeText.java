package com.onlyoffice.conversion.image;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Word 和演示文稿使用相同的单行替代文字限制。@author WangYunL */
public final class AlternativeText {
    private static final int MAX_TEXT = 500;

    private AlternativeText() {
    }

    public static String read(JsonNode description) {
        String text = description.asText("").trim();
        boolean textValid = !text.isEmpty() && text.length() <= MAX_TEXT;
        boolean invalidChar = text.codePoints().anyMatch(value -> Character.isISOControl(value)
            || value >= Character.MIN_SURROGATE && value <= Character.MAX_SURROGATE);
        if (!description.isTextual() || !textValid || invalidChar) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "替代文字须为 1 至 500 个字符的单行说明");
        }
        return text;
    }
}
