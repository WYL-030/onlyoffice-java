package com.onlyoffice.word.copy;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** 普通文字替换采用精确匹配，可用空替换值删除匹配片段。@author WangYunL */
public final class WordLiteralReplacement {
    private static final int MAX_LENGTH = 200;
    final String find;
    final String replacement;
    final String revision;

    private WordLiteralReplacement(String find, String replacement, String revision) {
        this.find = find;
        this.replacement = replacement;
        this.revision = revision;
    }

    public static WordLiteralReplacement read(JsonNode request) {
        String find = text(request.path("find"));
        String replacement = text(request.path("replacement"));
        if (find.trim().isEmpty() || find.equals(replacement)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请输入查找文字，并填写不同的替换内容");
        }
        return new WordLiteralReplacement(find, replacement, request.path("revision").asText(""));
    }

    private static String text(JsonNode value) {
        String text = value.asText("");
        if (!value.isTextual() || text.length() > MAX_LENGTH || text.codePoints().anyMatch(WordLiteralReplacement::invalidCharacter)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "查找和替换内容须为最多 200 字的单行纯文本");
        }
        return text;
    }

    private static boolean invalidCharacter(int value) {
        return Character.isISOControl(value) || value == 0xfffe || value == 0xffff
            || Character.getType(value) == Character.SURROGATE || value == 0x2028 || value == 0x2029;
    }
}
