package com.onlyoffice.word.creation;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 校验 OCR 导出页号与文本上限，统一处理 Word 不可表示的字符。@author WangYunL */
final class OcrWordRequest {
    private static final int MAX_PAGES = 200;
    private static final int MAX_CHARS = 400000;
    private static final int MAX_LINES = 12000;
    private static final int MAX_SOURCE_NAME = 200;
    private static final int REPLACEMENT = 0xfffd;
    final boolean pageHeadings;
    final List<Page> pages;

    private OcrWordRequest(boolean pageHeadings, List<Page> pages) {
        this.pageHeadings = pageHeadings;
        this.pages = pages;
    }

    static OcrWordRequest read(JsonNode request) {
        JsonNode items = request.path("pages");
        if (!items.isArray() || items.isEmpty() || items.size() > MAX_PAGES) {
            throw invalid("一次最多导出 200 页识别文字");
        }
        JsonNode headings = request.path("pageHeadings");
        if (!headings.isBoolean()) {
            throw invalid("缺少识别文字的分页设置");
        }
        Set<Integer> numbers = new HashSet<>();
        List<Page> pages = new ArrayList<>(items.size());
        long characters = 0;
        long lines = 0;
        for (JsonNode item : items) {
            JsonNode number = item.path("page");
            JsonNode value = item.path("text");
            if (!number.isIntegralNumber() || !number.canConvertToInt() || number.intValue() < 1 || !numbers.add(number.intValue())) {
                throw invalid("来源页号无效或重复");
            }
            if (!value.isTextual()) {
                throw invalid("识别结果应为文字");
            }
            String text = value.textValue();
            characters += text.length();
            if (characters > MAX_CHARS) {
                throw invalid("识别文字过多，请缩小导出范围");
            }
            String plain = normalize(text);
            lines += 1 + plain.chars().filter(character -> character == '\n').count();
            if (lines > MAX_LINES) {
                throw invalid("识别文字行数过多，请缩小导出范围");
            }
            pages.add(new Page(number.intValue(), plain, sourceName(item.path("sourceName"))));
        }
        if (pages.stream().allMatch(page -> page.text.trim().isEmpty())) {
            throw invalid("所选页没有可导出的识别文字");
        }
        pages.sort(Comparator.comparingInt(page -> page.number));
        return new OcrWordRequest(headings.booleanValue(), pages);
    }

    /** 图片批次可给文字段落附上原文件名，普通 PDF 页沿用原有标题。@author WangYunL */
    private static String sourceName(JsonNode value) {
        if (value.isMissingNode()) {
            return "";
        }
        String name = value.asText("");
        boolean invalidCharacter = name.codePoints().anyMatch(code -> Character.isISOControl(code) || !WordXmlCharacters.allows(code));
        if (!value.isTextual() || name.length() > MAX_SOURCE_NAME || invalidCharacter) {
            throw invalid("图片来源名称无效");
        }
        return name;
    }

    private static String normalize(String text) {
        String lines = text.replace("\r\n", "\n").replace('\r', '\n').replace('\f', '\n');
        StringBuilder normalized = new StringBuilder(lines.length());
        lines.codePoints().forEach(code -> normalized.appendCodePoint(WordXmlCharacters.allows(code) ? code : REPLACEMENT));
        return normalized.toString();
    }

    private static ResponseStatusException invalid(String error) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, error);
    }

    /** 一条已校对或已识别的源页记录。@author WangYunL */
    static final class Page {
        final int number;
        final String text;
        final String sourceName;

        Page(int number, String text, String sourceName) {
            this.number = number;
            this.text = text;
            this.sourceName = sourceName;
        }
    }
}
