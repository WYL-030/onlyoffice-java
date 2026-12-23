package com.onlyoffice.word.comparison;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 使用现有保留文字的坐标比较链接，同一链接跨游程时只报告一次。@author WangYunL */
final class WordHyperlinkComparison {
    private static final int MISSING = -1;
    private static final int MAX_CHANGES = 10000;
    private final WordHyperlinkPart original;
    private final WordHyperlinkPart revised;
    private final List<Change> changes = new ArrayList<>();
    private final Set<Long> reported = new HashSet<>();

    WordHyperlinkComparison(WordHyperlinkPart original, WordHyperlinkPart revised) {
        this.original = original;
        this.revised = revised;
    }

    void retained(int oldParagraph, int oldOffset, int newParagraph, int newOffset, int length) {
        List<WordHyperlinkPart.Span> oldSpans = original.spans(oldParagraph);
        List<WordHyperlinkPart.Span> newSpans = revised.spans(newParagraph);
        if (oldSpans.isEmpty() && newSpans.isEmpty()) {
            return;
        }
        Cursor left = new Cursor(oldSpans, oldOffset);
        Cursor right = new Cursor(newSpans, newOffset);
        int consumed = 0;
        while (consumed < length) {
            int a = oldOffset + consumed;
            int b = newOffset + consumed;
            WordHyperlinkPart.Span before = left.at(a);
            WordHyperlinkPart.Span after = right.at(b);
            compare(before, after, oldParagraph, a, newParagraph, b);
            consumed = Math.min(length, Math.min(left.boundary(before) - oldOffset, right.boundary(after) - newOffset));
        }
    }

    /** 替换范围完全位于两侧的同一链接内时，链接可随已配对的文字替换一并比较。@author WangYunL */
    void replaced(int oldParagraph, int oldStart, int oldEnd, int newParagraph, int newStart, int newEnd) {
        WordHyperlinkPart.Span before = new Cursor(original.spans(oldParagraph), oldStart).at(oldStart);
        WordHyperlinkPart.Span after = new Cursor(revised.spans(newParagraph), newStart).at(newStart);
        boolean entireOld = before != null && before.end >= oldEnd;
        boolean entireNew = after != null && after.end >= newEnd;
        if (entireOld && entireNew) {
            compare(before, after, oldParagraph, oldStart, newParagraph, newStart);
        }
    }

    private void compare(WordHyperlinkPart.Span before, WordHyperlinkPart.Span after, int oldParagraph, int oldOffset,
                         int newParagraph, int newOffset) {
        if (before != null) {
            before.seen = true;
        }
        if (after != null) {
            after.seen = true;
        }
        boolean different = before == null ? after != null : after == null || !before.destination.same(after.destination);
        if (different && reported.add(key(before, after))) {
            add(new Change(before, after, oldParagraph, oldOffset, newParagraph, newOffset));
        }
    }

    /** 整段文字被增删时仍保留其中的链接变化，另一侧用原有近邻锚点。@author WangYunL */
    List<Change> finish(int[] oldNearby, int[] newNearby) {
        for (WordHyperlinkPart.Span before : original.all()) {
            if (!before.seen) {
                add(new Change(before, null, before.paragraph, before.start, oldNearby[before.paragraph], MISSING));
            }
        }
        for (WordHyperlinkPart.Span after : revised.all()) {
            if (!after.seen) {
                add(new Change(null, after, newNearby[after.paragraph], MISSING, after.paragraph, after.start));
            }
        }
        changes.sort(Comparator.comparingInt((Change change) -> change.originalParagraph)
            .thenComparingInt(change -> change.originalOffset).thenComparingInt(change -> change.revisedOffset));
        return changes;
    }

    private void add(Change change) {
        if (changes.size() >= MAX_CHANGES) {
            throw MarkedDocxPair.tooLarge();
        }
        changes.add(change);
    }

    private static long key(WordHyperlinkPart.Span before, WordHyperlinkPart.Span after) {
        long left = before == null ? 0 : before.serial;
        long right = after == null ? 0 : after.serial;
        return (left << Integer.SIZE) | right;
    }

    /** 游标在同一段落的链接边界推进，普通文字区间可一次跳过。@author WangYunL */
    private static final class Cursor {
        private final List<WordHyperlinkPart.Span> spans;
        private int index;

        private Cursor(List<WordHyperlinkPart.Span> spans, int offset) {
            this.spans = spans;
            int low = 0;
            int high = spans.size();
            while (low < high) {
                int mid = (low + high) >>> 1;
                if (spans.get(mid).end <= offset) {
                    low = mid + 1;
                } else {
                    high = mid;
                }
            }
            index = low;
        }

        private WordHyperlinkPart.Span at(int offset) {
            while (index < spans.size() && spans.get(index).end <= offset) {
                index++;
            }
            return index < spans.size() && spans.get(index).start <= offset ? spans.get(index) : null;
        }

        private int boundary(WordHyperlinkPart.Span span) {
            if (span != null) {
                return span.end;
            }
            return index < spans.size() ? spans.get(index).start : Integer.MAX_VALUE;
        }
    }

    /** 链接摘要和对应位置独立于文字与格式标记。@author WangYunL */
    static final class Change {
        final String kind;
        final String before;
        final String after;
        final int originalParagraph;
        final int originalOffset;
        final int revisedParagraph;
        final int revisedOffset;
        final WordHyperlinkPart.Span source;
        // 已配对的正文可能两侧都有坐标，分别保留超链接对象实际存在的一侧。@author WangYunL
        final boolean hasOriginalLink;
        final boolean hasRevisedLink;

        private Change(WordHyperlinkPart.Span oldLink, WordHyperlinkPart.Span newLink, int oldParagraph, int oldOffset,
                       int newParagraph, int newOffset) {
            hasOriginalLink = oldLink != null;
            hasRevisedLink = newLink != null;
            kind = oldLink == null ? "新增链接" : newLink == null ? "移除链接" : "链接设置变化";
            before = oldLink == null ? "" : oldLink.destination.describe();
            after = newLink == null ? "" : newLink.destination.describe();
            originalParagraph = oldParagraph;
            originalOffset = oldLink == null ? oldOffset : oldLink.start;
            revisedParagraph = newParagraph;
            revisedOffset = newLink == null ? newOffset : newLink.start;
            source = oldLink == null ? newLink : oldLink;
        }

        boolean originalSource() {
            return !before.isEmpty();
        }
    }
}
