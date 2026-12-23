package com.onlyoffice.word.comparison;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 命中片段保留原文字和用于高亮的 UTF-16 坐标。@author WangYunL */
public final class ComparisonSearchWindow {
    private static final int CONTEXT = 34;
    public final String text;
    public final int start;
    public final int end;
    public final boolean clippedBefore;
    public final boolean clippedAfter;
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public final List<ComparisonSearchWindow> additionalWindows;
    private final int windowOffset;

    private ComparisonSearchWindow(String text, int start, int end, boolean clippedBefore, boolean clippedAfter,
                                   int windowOffset, List<ComparisonSearchWindow> additionalWindows) {
        this.text = text;
        this.start = start;
        this.end = end;
        this.clippedBefore = clippedBefore;
        this.clippedAfter = clippedAfter;
        this.windowOffset = windowOffset;
        this.additionalWindows = additionalWindows;
    }

    public static ComparisonSearchWindow first(Pattern phrase, String text) {
        return text == null ? null : first(phrase, text, 0, text.length());
    }

    /** 严格限定在实际发生变化的片段内，补充的原段落前后文不产生额外匹配。@author WangYunL */
    static ComparisonSearchWindow first(Pattern phrase, String text, int from, int to) {
        Matcher matcher = phrase.matcher(text).region(from, to);
        if (!matcher.find()) {
            return null;
        }
        int first = Math.max(from, matcher.start() - CONTEXT);
        int last = Math.min(to, matcher.end() + CONTEXT);
        if (first > from && Character.isLowSurrogate(text.charAt(first))) {
            first--;
        }
        if (last < to && Character.isLowSurrogate(text.charAt(last))) {
            last++;
        }
        return new ComparisonSearchWindow(text.substring(first, last), matcher.start() - first, matcher.end() - first,
            first > from, last < to, first, Collections.emptyList());
    }

    /** 首个片段兼容旧调用者，后续词仅在尚未覆盖其完整命中时附上独立片段。@author WangYunL */
    public static ComparisonSearchWindow combine(List<ComparisonSearchWindow> matches) {
        if (matches.isEmpty()) {
            return null;
        }
        ComparisonSearchWindow primary = matches.get(0);
        List<ComparisonSearchWindow> additional = new ArrayList<>();
        for (int index = 1; index < matches.size(); index++) {
            ComparisonSearchWindow match = matches.get(index);
            if (!primary.covers(match) && additional.stream().noneMatch(window -> window.covers(match))) {
                additional.add(match);
            }
        }
        if (additional.isEmpty()) {
            return primary;
        }
        return new ComparisonSearchWindow(primary.text, primary.start, primary.end, primary.clippedBefore, primary.clippedAfter,
            primary.windowOffset, Collections.unmodifiableList(additional));
    }

    private boolean covers(ComparisonSearchWindow match) {
        return windowOffset <= match.windowOffset + match.start && windowOffset + text.length() >= match.windowOffset + match.end;
    }

    /** 纯文本导出按同一顺序保留分散的命中片段和省略号。@author WangYunL */
    public String displayText() {
        StringBuilder output = new StringBuilder(fragmentText());
        for (ComparisonSearchWindow window : additionalWindows) {
            output.append(" · ").append(window.fragmentText());
        }
        return output.toString();
    }

    private String fragmentText() {
        return (clippedBefore ? "…" : "") + text + (clippedAfter ? "…" : "");
    }
}
