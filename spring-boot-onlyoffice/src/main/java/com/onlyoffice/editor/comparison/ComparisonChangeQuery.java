package com.onlyoffice.editor.comparison;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 解析差异搜索词，保留原有接口的整段词组匹配方式。@author WangYunL */
final class ComparisonChangeQuery {
    private static final int MAX_QUERY_LENGTH = 200;
    private static final String MATCH_TERMS = "matchTerms";
    private static final int CASE_FLAGS = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
    private static final char FULL_WIDTH_SPACE = '\u3000';
    private static final char FULL_WIDTH_FIRST = '\uFF01';
    private static final char FULL_WIDTH_LAST = '\uFF5E';
    private static final int WIDTH_OFFSET = FULL_WIDTH_FIRST - '!';
    private static final Pattern TERMS = Pattern.compile("\"([^\"]+)\"|(\\S+)", Pattern.UNICODE_CHARACTER_CLASS);

    private ComparisonChangeQuery() {
    }

    static List<Pattern> read(JsonNode request) {
        JsonNode input = request.path("query");
        String query = input.isTextual() ? input.textValue().trim() : "";
        if (query.isEmpty() || query.length() > MAX_QUERY_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "搜索文字须为 1 至 200 字符");
        }
        if (!request.path(MATCH_TERMS).booleanValue()) {
            return Collections.singletonList(Pattern.compile(query, Pattern.LITERAL | CASE_FLAGS));
        }
        Matcher matcher = TERMS.matcher(normalizeWidth(query));
        Set<String> values = new LinkedHashSet<>();
        while (matcher.find()) {
            String matched = matcher.group(1) == null ? matcher.group(2) : matcher.group(1);
            String value = matched.trim();
            if (!value.isEmpty()) {
                values.add(value);
            }
        }
        if (values.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请输入至少一个关键词");
        }
        List<Pattern> terms = new ArrayList<>(values.size());
        for (String value : values) {
            terms.add(widthInsensitivePattern(value));
        }
        return terms;
    }

    private static String normalizeWidth(String query) {
        char[] characters = query.toCharArray();
        for (int index = 0; index < characters.length; index++) {
            char value = characters[index];
            if (value == FULL_WIDTH_SPACE) {
                characters[index] = ' ';
            } else if (value >= FULL_WIDTH_FIRST && value <= FULL_WIDTH_LAST) {
                characters[index] = (char) (value - WIDTH_OFFSET);
            }
        }
        return new String(characters);
    }

    /** 字面词的可转换字符生成同值字符组，直接在未改写的原文上定位。@author WangYunL */
    private static Pattern widthInsensitivePattern(String value) {
        StringBuilder expression = new StringBuilder();
        int literalStart = 0;
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (character < ' ' || character > '~') {
                continue;
            }
            if (literalStart < index) {
                expression.append(Pattern.quote(value.substring(literalStart, index)));
            }
            int fullWidth = character == ' ' ? FULL_WIDTH_SPACE : character + WIDTH_OFFSET;
            expression.append("[\\x{").append(Integer.toHexString(character)).append("}\\x{")
                .append(Integer.toHexString(fullWidth)).append("}]");
            literalStart = index + 1;
        }
        if (literalStart < value.length()) {
            expression.append(Pattern.quote(value.substring(literalStart)));
        }
        return Pattern.compile(expression.toString(), CASE_FLAGS);
    }
}
