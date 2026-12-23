package com.onlyoffice.document.search;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 记录可以跨查询复用的当前文档文本、来源位置和取件上限。@author WangYunL */
final class SearchableDocumentText {
    static final int MAX_CHARACTERS = 240000;
    private static final int MAX_SECTIONS = 16000;
    private static final int PREFIX_LENGTH = 48;
    private static final int SUFFIX_LENGTH = 72;
    private static final Pattern WHITESPACE = Pattern.compile("[\\s\\p{Z}]+", Pattern.UNICODE_CHARACTER_CLASS);
    private final List<Section> sections = new ArrayList<>();
    private int characters;
    boolean partial;
    boolean unavailable;

    static String normalize(String text) {
        return WHITESPACE.matcher(text).replaceAll(" ").trim();
    }

    boolean add(String raw, String location, int page) {
        String normalized = normalize(raw);
        if (normalized.isEmpty()) {
            return true;
        }
        int remaining = MAX_CHARACTERS - characters;
        if (remaining <= 0 || sections.size() >= MAX_SECTIONS) {
            partial = true;
            return false;
        }
        int end = Math.min(remaining, normalized.length());
        if (end < normalized.length()) {
            partial = true;
            if (Character.isHighSurrogate(normalized.charAt(end - 1))) {
                end--;
            }
        }
        if (end > 0) {
            sections.add(new Section(normalized.substring(0, end), location, page));
            characters += end;
        }
        return !partial;
    }

    Map<String, Object> match(Pattern phrase) {
        for (Section section : sections) {
            String text = section.text;
            Matcher found = phrase.matcher(text);
            if (!found.find()) {
                continue;
            }
            int left = Math.max(0, found.start() - PREFIX_LENGTH);
            int right = Math.min(text.length(), found.end() + SUFFIX_LENGTH);
            if (Character.isLowSurrogate(text.charAt(left))) {
                left--;
            }
            if (right < text.length() && Character.isLowSurrogate(text.charAt(right))) {
                right++;
            }
            Map<String, Object> snippet = new LinkedHashMap<>(5);
            snippet.put("location", section.location);
            snippet.put("page", section.page);
            snippet.put("before", (left == 0 ? "" : "…") + text.substring(left, found.start()));
            snippet.put("match", found.group());
            snippet.put("after", text.substring(found.end(), right) + (right == text.length() ? "" : "…"));
            return snippet;
        }
        return null;
    }

    /** 标记段落、单元格、幻灯片或 PDF 页的文本单元。@author WangYunL */
    private static final class Section {
        final String text;
        final String location;
        final int page;

        Section(String text, String location, int page) {
            this.text = text;
            this.location = location;
            this.page = page;
        }
    }
}
