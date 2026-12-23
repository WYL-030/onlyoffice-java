package com.onlyoffice.word.comparison;

import org.apache.commons.collections4.Equator;
import org.apache.commons.collections4.sequence.CommandVisitor;
import org.apache.commons.collections4.sequence.SequencesComparator;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;

/** 在两份源文件各自的段落中定位可见文字修订，偏移沿用 Word 读写层的 UTF-16 坐标。@author WangYunL */
final class InPlaceTextDiff {
    private static final int PARAGRAPH_BREAK = -1;
    private static final int MAX_TEXT = 1000000;
    private static final int MAX_PARAGRAPHS = 30000;
    private static final int MAX_COMPARISONS = 8000000;

    private InPlaceTextDiff() {
    }

    /** 每个部件独立比较，同一行表格中的段落使用相同的连续组号。@author WangYunL */
    static Result compare(List<String> original, List<String> revised, List<Integer> originalGroups,
                          List<Integer> revisedGroups) {
        Document left = new Document(original, originalGroups);
        Document right = new Document(revised, revisedGroups);
        Budget budget = new Budget();
        List<Anchor> anchors = groupAnchors(left.groups, right.groups, false, budget);
        int leftStart = 0;
        int rightStart = 0;
        for (Anchor anchor : anchors) {
            compareRows(left, right, leftStart, anchor.left, rightStart, anchor.right, budget);
            leftStart = anchor.left + 1;
            rightStart = anchor.right + 1;
        }
        compareRows(left, right, leftStart, left.groups.size(), rightStart, right.groups.size(), budget);
        return new Result(left.marks, right.marks);
    }

    /** 完整行之间优先按未改动的首单元格对齐，避免相邻行相同的数值互相占用。@author WangYunL */
    private static void compareRows(Document left, Document right, int a, int b, int c, int d, Budget budget) {
        if (a == b || c == d) {
            left.markAll(a, b);
            right.markAll(c, d);
            return;
        }
        List<Anchor> anchors = groupAnchors(left.groups.subList(a, b), right.groups.subList(c, d), true, budget);
        int oldStart = a;
        int newStart = c;
        for (Anchor match : anchors) {
            int oldRow = a + match.left;
            int newRow = c + match.right;
            compareGap(left, right, oldStart, oldRow, newStart, newRow, budget);
            compareGap(left, right, oldRow, oldRow + 1, newRow, newRow + 1, budget);
            oldStart = oldRow + 1;
            newStart = newRow + 1;
        }
        compareGap(left, right, oldStart, b, newStart, d, budget);
    }

    private static List<Anchor> groupAnchors(List<Group> oldGroups, List<Group> newGroups,
                                            boolean useRowKey, Budget budget) {
        Tokens<String> left = new Tokens<>();
        Tokens<String> right = new Tokens<>();
        addGroupKeys(oldGroups, useRowKey, left);
        addGroupKeys(newGroups, useRowKey, right);
        List<Anchor> anchors = new ArrayList<>();
        matches(left.values, right.values, budget,
            (a, b) -> anchors.add(new Anchor(left.index.get(a), right.index.get(b))));
        return anchors;
    }

    private static void addGroupKeys(List<Group> groups, boolean useRowKey, Tokens<String> target) {
        for (int i = 0; i < groups.size(); i++) {
            String value = useRowKey ? groups.get(i).rowKey : groups.get(i).signature;
            if (value != null) {
                target.add(value, i);
            }
        }
    }

    private static void compareGap(Document left, Document right, int a, int b, int c, int d, Budget budget) {
        if (a == b || c == d) {
            left.markAll(a, b);
            right.markAll(c, d);
            return;
        }
        int leftFrom = left.groups.get(a).from;
        int leftTo = left.groups.get(b - 1).to;
        int rightFrom = right.groups.get(c).from;
        int rightTo = right.groups.get(d - 1).to;
        if (b == a + 1 && d == c + 1 && leftTo - leftFrom == rightTo - rightFrom) {
            for (int i = 0; i < leftTo - leftFrom; i++) {
                compareText(left, right, leftFrom + i, leftFrom + i + 1, rightFrom + i, rightFrom + i + 1, budget);
            }
        } else {
            compareText(left, right, leftFrom, leftTo, rightFrom, rightTo, budget);
        }
    }

    private static void compareText(Document left, Document right, int a, int b, int c, int d, Budget budget) {
        List<Integer> oldText = left.codePoints(a, b);
        List<Integer> newText = right.codePoints(c, d);
        BitSet oldKept = new BitSet(oldText.size());
        BitSet newKept = new BitSet(newText.size());
        matches(oldText, newText, budget, (i, j) -> {
            oldKept.set(i);
            newKept.set(j);
        });
        left.apply(a, b, oldKept);
        right.apply(c, d, newKept);
    }

    /** 先消去相同前后缀与对侧不存在的标记，再对重叠区域求最短编辑序列。@author WangYunL */
    private static <T> void matches(List<T> a, List<T> b, Budget budget, BiConsumer<Integer, Integer> keep) {
        int start = 0;
        int endA = a.size();
        int endB = b.size();
        while (start < endA && start < endB && a.get(start).equals(b.get(start))) {
            keep.accept(start, start);
            start++;
        }
        while (start < endA && start < endB && a.get(endA - 1).equals(b.get(endB - 1))) {
            endA--;
            endB--;
        }
        if (start < endA && start < endB) {
            Set<T> common = new HashSet<>(a.subList(start, endA));
            common.retainAll(new HashSet<>(b.subList(start, endB)));
            if (!common.isEmpty()) {
                Tokens<T> left = included(a, start, endA, common);
                Tokens<T> right = included(b, start, endB, common);
                new SequencesComparator<>(left.values, right.values, budget)
                    .getScript().visit(new KeptVisitor<>(left, right, keep));
            }
        }
        while (endA < a.size()) {
            keep.accept(endA++, endB++);
        }
    }

    private static <T> Tokens<T> included(List<T> source, int from, int to, Set<T> common) {
        Tokens<T> tokens = new Tokens<>();
        for (int i = from; i < to; i++) {
            T token = source.get(i);
            if (common.contains(token)) {
                tokens.add(token, i);
            }
        }
        return tokens;
    }

    private static ResponseStatusException limit() {
        return new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE,
            "文档文字较多或差异过于密集，可切换到修订视图或下载修订稿");
    }

    /** 多个变化区间共用逐次比较预算，超过精确计算范围时明确返回超限。@author WangYunL */
    private static final class Budget implements Equator<Object> {
        private int remaining = MAX_COMPARISONS;

        @Override
        public boolean equate(Object left, Object right) {
            if (--remaining < 0) {
                throw limit();
            }
            return left.equals(right);
        }

        @Override
        public int hash(Object value) {
            return value.hashCode();
        }
    }

    /** 按原始输入旁路保存索引，重复的相同字符仍有各自坐标。@author WangYunL */
    private static final class Tokens<T> {
        final List<T> values = new ArrayList<>();
        final List<Integer> index = new ArrayList<>();

        void add(T item, int position) {
            values.add(item);
            index.add(position);
        }
    }

    /** 仅回传最短编辑序列中保留的两侧位置。@author WangYunL */
    private static final class KeptVisitor<T> implements CommandVisitor<T> {
        private final Tokens<T> a;
        private final Tokens<T> b;
        private final BiConsumer<Integer, Integer> keep;
        private int i;
        private int j;

        KeptVisitor(Tokens<T> a, Tokens<T> b, BiConsumer<Integer, Integer> keep) {
            this.a = a;
            this.b = b;
            this.keep = keep;
        }

        @Override
        public void visitKeepCommand(T unused) {
            keep.accept(a.index.get(i++), b.index.get(j++));
        }

        @Override
        public void visitDeleteCommand(T unused) { i++; }

        @Override
        public void visitInsertCommand(T unused) { j++; }
    }

    /** 对应的旧行和新行。@author WangYunL */
    private static final class Anchor {
        final int left;
        final int right;

        Anchor(int left, int right) {
            this.left = left;
            this.right = right;
        }
    }

    /** 一个普通段落或一整行表格；XML 文字不能出现零字符，可用作段落边界。@author WangYunL */
    private static final class Group {
        final int from;
        final int to;
        final String signature;
        final String rowKey;

        Group(List<String> text, int from, int to) {
            this.from = from;
            this.to = to;
            this.signature = String.join("\u0000", text.subList(from, to));
            String first = text.get(from);
            this.rowKey = to > from + 1 && !first.isEmpty() ? first : null;
        }
    }

    /** 段落文本和所属结构保留在各自版本内，字符比较不改写源文档。@author WangYunL */
    private static final class Document {
        final List<String> text;
        final List<Group> groups = new ArrayList<>();
        final List<BitSet> marks = new ArrayList<>();

        Document(List<String> text, List<Integer> grouping) {
            if (text.size() > MAX_PARAGRAPHS) {
                throw limit();
            }
            if (text.size() != grouping.size()) {
                throw new IllegalArgumentException("段落数量与分组数量不一致");
            }
            this.text = text;
            int total = 0;
            int groupStart = 0;
            for (int i = 0; i < text.size(); i++) {
                int length = text.get(i).length();
                if (length > MAX_TEXT - total) {
                    throw limit();
                }
                total += length;
                marks.add(new BitSet());
                if (i + 1 == text.size() || !Objects.equals(grouping.get(i), grouping.get(i + 1))) {
                    groups.add(new Group(text, groupStart, i + 1));
                    groupStart = i + 1;
                }
            }
        }

        void markAll(int from, int to) {
            for (int i = from; i < to; i++) {
                Group group = groups.get(i);
                for (int p = group.from; p < group.to; p++) {
                    marks.get(p).set(0, text.get(p).length());
                }
            }
        }

        List<Integer> codePoints(int from, int to) {
            List<Integer> points = new ArrayList<>();
            for (int i = from; i < to; i++) {
                if (i > from) {
                    points.add(PARAGRAPH_BREAK);
                }
                text.get(i).codePoints().forEach(points::add);
            }
            return points;
        }

        void apply(int from, int to, BitSet kept) {
            int token = 0;
            for (int p = from; p < to; p++) {
                String s = text.get(p);
                for (int offset = 0; offset < s.length(); token++) {
                    int next = offset + Character.charCount(s.codePointAt(offset));
                    if (!kept.get(token)) {
                        marks.get(p).set(offset, next);
                    }
                    offset = next;
                }
                token++;
            }
        }
    }

    /** 按段落顺序返回各侧需标记的 UTF-16 位置。@author WangYunL */
    static final class Result {
        final List<BitSet> original;
        final List<BitSet> revised;

        Result(List<BitSet> original, List<BitSet> revised) {
            this.original = original;
            this.revised = revised;
        }
    }
}
