package com.onlyoffice.word.copy;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** 明确选择一个字体名和一个替换字体名，不接受主题引用作为目标。@author WangYunL */
public final class WordFontReplacement {
    private static final int MAX_NAME = 250;
    final String from;
    final String to;
    final String revision;

    private WordFontReplacement(String from, String to, String revision) {
        this.from = from;
        this.to = to;
        this.revision = revision;
    }

    public static WordFontReplacement read(JsonNode request) {
        String from = name(request.path("from"));
        String to = name(request.path("to"));
        if (from.equalsIgnoreCase(to)) {
            throw invalid();
        }
        return new WordFontReplacement(from, to, request.path("revision").asText(""));
    }

    private static String name(JsonNode input) {
        String value = input.asText("").trim();
        boolean themeReference = value.startsWith("+mj-") || value.startsWith("+mn-");
        if (!input.isTextual() || value.isEmpty() || value.length() > MAX_NAME || themeReference
            || value.codePoints().anyMatch(WordFontReplacement::invalidCharacter)) {
            throw invalid();
        }
        return value;
    }

    private static boolean invalidCharacter(int value) {
        return Character.isISOControl(value) || value == 0xfffe || value == 0xffff
            || Character.getType(value) == Character.SURROGATE;
    }

    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "请填写两个不同的有效字体名称");
    }
}
