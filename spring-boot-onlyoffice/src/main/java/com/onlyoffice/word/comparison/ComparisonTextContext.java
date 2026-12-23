package com.onlyoffice.word.comparison;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/** 根据原位着色采用的字符坐标按需提取前后文，段落文本在同次比较中共用。@author WangYunL */
public final class ComparisonTextContext {
    private static final int CONTEXT_LENGTH = 80;
    private static final int CHANGED_LENGTH = 240;
    private final Range original;
    private final Range revised;

    ComparisonTextContext(Range original, Range revised) {
        this.original = original;
        this.revised = revised;
    }

    /** 仅对当前所选变更生成有界窗口，单侧整段增删时保留空缺。@author WangYunL */
    public Map<String, Map<String, Object>> window() {
        Map<String, Map<String, Object>> view = new LinkedHashMap<>(4);
        view.put("original", original == null ? null : original.window());
        view.put("revised", revised == null ? null : revised.window());
        return view;
    }

    /** 搜索源字符区间中的完整改动，超出清单摘要和前后文裁剪长度的文字也能命中。@author WangYunL */
    public ComparisonSearchWindow search(boolean fromOriginal, Pattern phrase) {
        Range range = fromOriginal ? original : revised;
        return range == null ? null : ComparisonSearchWindow.first(phrase, range.text, range.start, range.end);
    }

    /** 只返回已有正文对齐依据的段落，缺少参照时保持空侧。@author WangYunL */
    int paragraph(boolean fromOriginal) {
        Range range = fromOriginal ? original : revised;
        return range == null ? -1 : range.paragraph;
    }

    /** 数字分析直接使用原段落及文字区间。@author WangYunL */
    Range numberRange(boolean fromOriginal) {
        return fromOriginal ? original : revised;
    }

    /** 重复改动比较使用变更区间全量字符，空侧和零长度参照都视为无改动文字。@author WangYunL */
    String changedText(boolean fromOriginal) {
        Range range = fromOriginal ? original : revised;
        return range == null ? "" : range.text.substring(range.start, range.end);
    }

    /** 零长度参照来自差异紧邻的哪一侧保留文字。@author WangYunL */
    enum Retained {
        /** 差异本身的非空区间。 */
        NONE,
        /** 改动前的保留文字。 */
        LEADING,
        /** 改动后的保留文字。 */
        FOLLOWING,
        /** 前后保留文字共用同一参照坐标。 */
        BOTH;

        boolean leading() {
            return this == LEADING || this == BOTH;
        }

        boolean following() {
            return this == FOLLOWING || this == BOTH;
        }
    }

    /** 字符偏移始终使用与原位标记相同的 UTF-16 坐标，裁剪时保留 Unicode 字符完整性。@author WangYunL */
    static final class Range {
        private final String label;
        final String text;
        final int start;
        final int end;
        final Retained retained;
        private final int paragraph;

        Range(String label, String text, int paragraph, int start, int end, Retained retained) {
            this.label = label;
            this.text = text;
            this.paragraph = paragraph;
            this.start = start;
            this.end = end;
            this.retained = retained;
        }

        private Map<String, Object> window() {
            int first = start;
            for (int i = 0; i < CONTEXT_LENGTH && first > 0; i++) {
                first -= Character.charCount(text.codePointBefore(first));
            }
            int shownChange = boundForward(start, end, CHANGED_LENGTH);
            int last = boundForward(end, text.length(), CONTEXT_LENGTH);
            Map<String, Object> view = new LinkedHashMap<>(12);
            view.put("label", label);
            view.put("leading", text.substring(first, start));
            view.put("changed", text.substring(start, shownChange));
            view.put("trailing", text.substring(end, last));
            view.put("leadingClipped", first > 0);
            view.put("changedClipped", shownChange < end);
            view.put("trailingClipped", last < text.length());
            return view;
        }

        private int boundForward(int offset, int limit, int count) {
            int index = offset;
            for (int i = 0; i < count && index < limit; i++) {
                index += Character.charCount(text.codePointAt(index));
            }
            return index;
        }
    }
}
