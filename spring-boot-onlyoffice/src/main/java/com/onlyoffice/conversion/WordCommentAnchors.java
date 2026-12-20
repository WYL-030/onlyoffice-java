package com.onlyoffice.conversion;

import org.w3c.dom.Element;

import java.util.LinkedHashMap;
import java.util.Map;

/** 与可见文字投影共享段落及 UTF-16 偏移，支持范围批注和单点批注。@author WangYunL */
final class WordCommentAnchors {
    private static final String START = "commentRangeStart";
    private static final String END = "commentRangeEnd";
    private static final String REFERENCE = "commentReference";
    private final Map<String, Range> entries = new LinkedHashMap<>();

    void capture(String tag, Element element, int paragraph, int offset) {
        if (!START.equals(tag) && !END.equals(tag) && !REFERENCE.equals(tag)) {
            return;
        }
        String id = WordFormattingValues.attribute(element, "id");
        if (id.isEmpty()) {
            return;
        }
        Range range = entries.computeIfAbsent(id, key -> new Range());
        switch (tag) {
            case START: if (range.start == null) {
                range.start = new Point(paragraph, offset);
            } break;
            case END: if (range.end == null) {
                range.end = new Point(paragraph, offset);
            } break;
            default: if (range.reference == null) {
                range.reference = new Point(paragraph, offset);
            } break;
        }
    }

    Map<String, Range> entries() {
        return entries;
    }

    /** 优先使用选区起点，也识别只有引用或终点的单点批注。@author WangYunL */
    static final class Range {
        private Point start;
        private Point end;
        private Point reference;

        Point start() {
            return start != null ? start : end != null ? end : reference;
        }

        Point end() {
            return end != null ? end : start();
        }
    }

    /** 位置索引来自原文的可见段落与字符投影。@author WangYunL */
    static final class Point {
        final int paragraph;
        final int offset;

        private Point(int paragraph, int offset) {
            this.paragraph = paragraph;
            this.offset = offset;
        }
    }
}
