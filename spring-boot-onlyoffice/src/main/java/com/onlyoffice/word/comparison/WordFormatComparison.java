package com.onlyoffice.word.comparison;

import com.onlyoffice.word.xml.WordFormattingStyles;
import com.onlyoffice.word.xml.WordFormattingValues;
import com.onlyoffice.word.xml.WordMarkPart;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;

/** 在既有文字对齐的相同片段中比较格式，合并相同变化的相邻游程。@author WangYunL */
final class WordFormatComparison {
    private static final int MAX_CHANGES = 10000;
    private final Side original;
    private final Side revised;
    private final List<Change> changes = new ArrayList<>();

    WordFormatComparison(WordMarkPart oldPart, WordFormattingStyles oldStyles, int oldCount,
                         WordMarkPart newPart, WordFormattingStyles newStyles, int newCount) {
        original = new Side(oldPart, oldStyles, oldCount);
        revised = new Side(newPart, newStyles, newCount);
    }

    void retained(int oldParagraph, int oldOffset, int newParagraph, int newOffset, int length) {
        WordFormattingStyles.Paragraph left = original.at(oldParagraph);
        WordFormattingStyles.Paragraph right = revised.at(newParagraph);
        int a = left.spanAt(oldOffset);
        int b = right.spanAt(newOffset);
        int consumed = 0;
        while (consumed < length) {
            WordFormattingStyles.Span oldSpan = left.spans.get(a);
            WordFormattingStyles.Span newSpan = right.spans.get(b);
            int end = Math.min(length, Math.min(oldSpan.end - oldOffset, newSpan.end - newOffset));
            WordFormattingValues.Delta delta = WordFormattingValues.between(oldSpan.values, newSpan.values);
            if (delta != null) {
                Change change = new Change(oldParagraph, oldOffset + consumed, newParagraph, newOffset + consumed, end - consumed, delta);
                stamp(change);
                add(change, true);
            }
            consumed = end;
            if (oldOffset + end == oldSpan.end) {
                a++;
            }
            if (newOffset + end == newSpan.end) {
                b++;
            }
        }
    }

    /** 完整文字成对的段落才比较对齐，合并和拆分段落以原有文字变化为准。@author WangYunL */
    void alignment(int oldParagraph, int newParagraph, int length) {
        String a = original.at(oldParagraph).alignment;
        String b = revised.at(newParagraph).alignment;
        if (!a.equals(b)) {
            Change change = new Change(oldParagraph, 0, newParagraph, 0, length,
                new WordFormattingValues.Delta("段落 " + a, "段落 " + b));
            stamp(change);
            add(change, false);
        }
    }

    List<BitSet> marks(boolean fromOriginal) {
        return (fromOriginal ? original : revised).marks;
    }

    List<Change> changes() {
        return changes;
    }

    private void stamp(Change change) {
        original.marks.get(change.originalParagraph).set(change.originalOffset, change.originalOffset + change.length);
        revised.marks.get(change.revisedParagraph).set(change.revisedOffset, change.revisedOffset + change.length);
    }

    private void add(Change change, boolean join) {
        Change last = changes.isEmpty() ? null : changes.get(changes.size() - 1);
        if (join && last != null && last.continues(change)) {
            last.length += change.length;
            return;
        }
        if (changes.size() >= MAX_CHANGES) {
            throw MarkedDocxPair.tooLarge();
        }
        changes.add(change);
    }

    /** 只解析存在对应文字的段落，以免格式比较重复构造正文。@author WangYunL */
    private static final class Side {
        private final WordMarkPart part;
        private final WordFormattingStyles styles;
        private final WordFormattingStyles.Paragraph[] cached;
        private final List<BitSet> marks;

        private Side(WordMarkPart part, WordFormattingStyles styles, int count) {
            this.part = part;
            this.styles = styles;
            cached = new WordFormattingStyles.Paragraph[count];
            marks = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                marks.add(new BitSet());
            }
        }

        private WordFormattingStyles.Paragraph at(int index) {
            if (cached[index] == null) {
                cached[index] = styles.paragraph(part.paragraphElement(index), part.paragraphRuns(index));
            }
            return cached[index];
        }
    }

    /** 格式差异保留原稿与新版的具体段落和起始字符。@author WangYunL */
    static final class Change {
        final int originalParagraph;
        final int originalOffset;
        final int revisedParagraph;
        final int revisedOffset;
        final WordFormattingValues.Delta delta;
        int length;

        private Change(int originalParagraph, int originalOffset, int revisedParagraph, int revisedOffset, int length,
                       WordFormattingValues.Delta delta) {
            this.originalParagraph = originalParagraph;
            this.originalOffset = originalOffset;
            this.revisedParagraph = revisedParagraph;
            this.revisedOffset = revisedOffset;
            this.length = length;
            this.delta = delta;
        }

        private boolean continues(Change next) {
            boolean sameParagraphs = originalParagraph == next.originalParagraph && revisedParagraph == next.revisedParagraph;
            boolean contiguous = originalOffset + length == next.originalOffset && revisedOffset + length == next.revisedOffset;
            return sameParagraphs && contiguous && delta.same(next.delta);
        }
    }
}
