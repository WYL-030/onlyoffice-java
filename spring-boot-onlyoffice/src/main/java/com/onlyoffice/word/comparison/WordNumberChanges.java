package com.onlyoffice.word.comparison;

import com.onlyoffice.word.comparison.ComparisonTextContext.Range;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;

/** 根据原位文字区间识别受影响的完整数字，保留原格式和正负号。@author WangYunL */
final class WordNumberChanges {
    private static final int MAX_VALUES = 6;
    private static final int MAX_DISPLAY_LENGTH = 64;
    private static final String SIGNS = "+-−＋－±";
    private static final String DECIMAL_POINTS = ".．";
    private static final String NUMBER_SEPARATORS = ".．,，";
    private static final String EXPONENT_MARKS = "eEｅＥ";
    private static final String PERCENT_SIGNS = "%％‰";
    private final Map<String, List<Span>> tokens = new IdentityHashMap<>();

    void describe(Map<String, String> entry, ComparisonTextContext context) {
        Range original = context.numberRange(true);
        Range revised = context.numberRange(false);
        List<Span> before = affected(original);
        List<Span> after = affected(revised);
        if (before.isEmpty() && after.isEmpty()) {
            return;
        }
        if (!before.isEmpty() && after.isEmpty()) {
            after = reference(revised, original, before);
        } else if (!after.isEmpty() && before.isEmpty()) {
            before = reference(original, revised, after);
        }
        String originalNumbers = before.isEmpty() ? null : summary(original, before);
        String revisedNumbers = after.isEmpty() ? null : summary(revised, after);
        if (originalNumbers != null) {
            entry.put("originalNumbers", originalNumbers);
        }
        if (revisedNumbers != null) {
            entry.put("revisedNumbers", revisedNumbers);
        }
        entry.put("numberDirection", WordNumericDirection.between(originalNumbers, revisedNumbers).code);
        String amount = WordNumericDirection.difference(originalNumbers, revisedNumbers);
        if (!amount.isEmpty()) {
            entry.put("numberDelta", amount);
        }
    }

    /** 只取与实际变更相交的数字，附近未改动的数字不算命中。@author WangYunL */
    private List<Span> affected(Range range) {
        if (range == null || range.start == range.end) {
            return Collections.emptyList();
        }
        List<Span> numbers = tokens.computeIfAbsent(range.text, WordNumberChanges::scan);
        int from = firstTouching(numbers, range.start);
        List<Span> result = new ArrayList<>(MAX_VALUES + 1);
        for (int i = from; i < numbers.size() && result.size() <= MAX_VALUES; i++) {
            Span span = numbers.get(i);
            if (span.start >= range.end) {
                break;
            }
            if (span.end > range.start) {
                result.add(span);
            }
        }
        return result;
    }

    /** 单侧插删数字的一部分时，用对齐光标两端的保留文字核验对侧完整数字。@author WangYunL */
    private List<Span> reference(Range opposite, Range changed, List<Span> hits) {
        if (opposite == null || opposite.start != opposite.end) {
            return Collections.emptyList();
        }
        List<Span> numbers = tokens.computeIfAbsent(opposite.text, WordNumberChanges::scan);
        for (int i = firstTouching(numbers, opposite.start); i < numbers.size(); i++) {
            Span candidate = numbers.get(i);
            if (candidate.start > opposite.start) {
                break;
            }
            for (Span hit : hits) {
                if (retained(opposite, candidate, changed, hit)) {
                    return Collections.singletonList(candidate);
                }
            }
        }
        return Collections.emptyList();
    }

    private static boolean retained(Range opposite, Span candidate, Range changed, Span hit) {
        int prefix = Math.max(0, changed.start - hit.start);
        int suffix = Math.max(0, hit.end - changed.end);
        if (prefix + suffix > 0 && exactRetained(opposite, candidate, changed, hit, prefix, suffix)) {
            return true;
        }
        // 一个数字中有多段改动时，以同一侧已对齐的邻接字符确认对应数字。@author WangYunL
        boolean leading = opposite.retained.leading() && prefix > 0 && candidate.start < opposite.start;
        if (leading && opposite.text.codePointBefore(opposite.start) == changed.text.codePointBefore(changed.start)) {
            return true;
        }
        return opposite.retained.following() && suffix > 0 && opposite.start < candidate.end
            && opposite.text.codePointAt(opposite.start) == changed.text.codePointAt(changed.end);
    }

    private static boolean exactRetained(Range opposite, Span candidate, Range changed, Span hit, int prefix, int suffix) {
        return opposite.start - candidate.start == prefix && candidate.end - opposite.start == suffix
            && opposite.text.regionMatches(candidate.start, changed.text, hit.start, prefix)
            && opposite.text.regionMatches(opposite.start, changed.text, hit.end - suffix, suffix);
    }

    private static int firstTouching(List<Span> numbers, int position) {
        int low = 0;
        int high = numbers.size();
        while (low < high) {
            int middle = (low + high) >>> 1;
            if (numbers.get(middle).end < position) {
                low = middle + 1;
            } else {
                high = middle;
            }
        }
        return low;
    }

    private static String summary(Range range, List<Span> spans) {
        StringJoiner joined = new StringJoiner("、");
        for (int i = 0; i < Math.min(spans.size(), MAX_VALUES); i++) {
            Span span = spans.get(i);
            int end = Math.min(span.end, span.start + MAX_DISPLAY_LENGTH);
            if (end < span.end && Character.isLowSurrogate(range.text.charAt(end))) {
                end--;
            }
            joined.add(range.text.substring(span.start, end) + (end < span.end ? "…" : ""));
        }
        return spans.size() > MAX_VALUES ? joined.toString() + "、…" : joined.toString();
    }

    /** 按字符顺序扫描，长数字及分隔符串也能在有限步内处理。@author WangYunL */
    private static List<Span> scan(String text) {
        List<Span> values = new ArrayList<>();
        int offset = 0;
        while (offset < text.length()) {
            int end = numberEnd(text, offset);
            if (end == offset) {
                offset += Character.charCount(text.codePointAt(offset));
            } else {
                values.add(new Span(offset, end));
                offset = end;
            }
        }
        return values;
    }

    private static int numberEnd(String text, int start) {
        int first = signedStart(text, start);
        int cursor = digits(text, first);
        if (cursor == first) {
            if (!has(text, first, DECIMAL_POINTS)) {
                return start;
            }
            cursor = digits(text, first + 1);
            if (cursor == first + 1) {
                return start;
            }
        }
        while (has(text, cursor, NUMBER_SEPARATORS)) {
            int end = digits(text, cursor + 1);
            if (end == cursor + 1) {
                break;
            }
            cursor = end;
        }
        if (has(text, cursor, EXPONENT_MARKS)) {
            int exponentStart = signedStart(text, cursor + 1);
            int exponentEnd = digits(text, exponentStart);
            if (exponentEnd > exponentStart) {
                cursor = exponentEnd;
            }
        }
        return has(text, cursor, PERCENT_SIGNS) ? cursor + 1 : cursor;
    }

    private static int digits(String text, int start) {
        int end = start;
        while (end < text.length()) {
            int code = text.codePointAt(end);
            if (!Character.isDigit(code)) {
                break;
            }
            end += Character.charCount(code);
        }
        return end;
    }

    private static int signedStart(String text, int start) {
        return has(text, start, SIGNS) ? start + 1 : start;
    }

    private static boolean has(String text, int position, String candidates) {
        return position < text.length() && candidates.indexOf(text.charAt(position)) >= 0;
    }

    /** 原始段落中的数字起点和终点。@author WangYunL */
    private static final class Span {
        final int start;
        final int end;

        Span(int start, int end) {
            this.start = start;
            this.end = end;
        }
    }
}
