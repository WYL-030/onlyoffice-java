package com.onlyoffice.word.comparison;

import com.onlyoffice.word.xml.WordCommentAnchors;
import com.onlyoffice.word.xml.WordCommentDefinitions;
import com.onlyoffice.word.xml.WordMarkPart;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

/** 在同一比较部件内配对批注讨论，兼容批注与关系编号被重新生成的文件。@author WangYunL */
final class WordCommentComparison {
    private static final int MISSING = -1;
    private final List<Placed> left;
    private final List<Placed> right;
    private final List<String> oldText;
    private final List<String> newText;
    private final int[] originalMatch;
    private final int[] revisedMatch;
    private final int[] pairs;
    private final boolean[] claimed;

    WordCommentComparison(WordCommentDefinitions original, WordCommentDefinitions revised, WordMarkPart oldPart, WordMarkPart newPart,
                          List<String> oldText, List<String> newText, int[] originalMatch, int[] revisedMatch) {
        left = placed(original, oldPart.commentAnchors());
        right = placed(revised, newPart.commentAnchors());
        this.oldText = oldText;
        this.newText = newText;
        this.originalMatch = originalMatch;
        this.revisedMatch = revisedMatch;
        pairs = new int[left.size()];
        Arrays.fill(pairs, MISSING);
        claimed = new boolean[right.size()];
    }

    private static List<Placed> placed(WordCommentDefinitions source, WordCommentAnchors anchors) {
        List<Placed> result = new ArrayList<>();
        for (Map.Entry<String, WordCommentAnchors.Range> marked : anchors.entries().entrySet()) {
            WordCommentDefinitions.Discussion comment = source.discussion(marked.getKey());
            if (comment != null) {
                result.add(new Placed(comment, marked.getValue()));
            }
        }
        result.sort(Comparator.comparingInt((Placed item) -> item.start.paragraph).thenComparingInt(item -> item.start.offset));
        return result;
    }

    List<Change> changes() {
        if (!left.isEmpty() && !right.isEmpty()) {
            match((item, original) -> identity(item), true);
            match((item, original) -> anchored(item, original, true), false);
            match((item, original) -> anchored(item, original, false), false);
            match((item, original) -> unchangedText(item), true);
            match((item, original) -> edited(item, original), true);
        }
        List<Change> result = new ArrayList<>();
        for (int i = 0; i < left.size(); i++) {
            Placed before = left.get(i);
            Placed after = pairs[i] < 0 ? null : right.get(pairs[i]);
            if (after == null) {
                result.add(new Change(before, null, false, true));
                continue;
            }
            boolean moved = different(before.start, after.start) || different(before.end, after.end);
            boolean changed = !before.thread.same(after.thread);
            if (moved || changed) {
                result.add(new Change(before, after, moved, changed));
            }
        }
        for (int i = 0; i < right.size(); i++) {
            if (!claimed[i]) {
                result.add(new Change(null, right.get(i), false, true));
            }
        }
        return result;
    }

    private static List<Object> identity(Placed item) {
        WordCommentDefinitions.Entry root = item.thread.root;
        return root.identifier.isEmpty() ? null : Arrays.asList(root.author, root.identifier);
    }

    private static List<Object> unchangedText(Placed item) {
        WordCommentDefinitions.Entry root = item.thread.root;
        return root.text.isEmpty() ? null : Arrays.asList(root.author, root.text);
    }

    private List<Object> anchored(Placed item, boolean original, boolean exact) {
        int paragraph = pairedParagraph(item.start.paragraph, original);
        if (paragraph < 0) {
            return null;
        }
        WordCommentDefinitions.Entry root = item.thread.root;
        return exact ? Arrays.asList(paragraph, item.start.offset, root.author, root.text) : Arrays.asList(paragraph, root.author, root.text);
    }

    private List<Object> edited(Placed item, boolean original) {
        int paragraph = pairedParagraph(item.start.paragraph, original);
        return paragraph < 0 ? null : Arrays.asList(paragraph, item.start.offset, item.thread.root.author);
    }

    private int pairedParagraph(int paragraph, boolean original) {
        if (!original) {
            return paragraph;
        }
        int matching = originalMatch[paragraph];
        if (matching >= 0 && revisedMatch[matching] == paragraph) {
            return matching;
        }
        boolean oldBlank = oldText.get(paragraph).isEmpty();
        boolean newBlank = paragraph < newText.size() && newText.get(paragraph).isEmpty();
        return oldBlank && newBlank ? paragraph : MISSING;
    }

    private boolean different(WordCommentAnchors.Point before, WordCommentAnchors.Point after) {
        int corresponding = pairedParagraph(before.paragraph, true);
        if (corresponding < 0) {
            return before.paragraph != after.paragraph;
        }
        if (corresponding != after.paragraph) {
            return true;
        }
        // 文本插入导致锚点字符偏移时，仍以同一个已配对段落为准。@author WangYunL
        return before.offset != after.offset && oldText.get(before.paragraph).equals(newText.get(after.paragraph));
    }

    private void match(BiFunction<Placed, Boolean, List<Object>> keyFor, boolean unique) {
        Map<List<Object>, Deque<Integer>> originals = new HashMap<>(16);
        Map<List<Object>, Deque<Integer>> revisions = new HashMap<>(16);
        for (int i = 0; i < left.size(); i++) {
            if (pairs[i] < 0) {
                put(originals, keyFor.apply(left.get(i), true), i);
            }
        }
        for (int i = 0; i < right.size(); i++) {
            if (!claimed[i]) {
                put(revisions, keyFor.apply(right.get(i), false), i);
            }
        }
        for (Map.Entry<List<Object>, Deque<Integer>> slot : originals.entrySet()) {
            Deque<Integer> before = slot.getValue();
            Deque<Integer> after = revisions.get(slot.getKey());
            if (after == null) {
                continue;
            }
            boolean ambiguous = before.size() != 1 || after.size() != 1;
            if (unique && ambiguous) {
                continue;
            }
            while (!before.isEmpty() && !after.isEmpty()) {
                int i = before.removeFirst();
                int j = after.removeFirst();
                pairs[i] = j;
                claimed[j] = true;
            }
        }
    }

    private static void put(Map<List<Object>, Deque<Integer>> groups, List<Object> key, int index) {
        if (key != null) {
            groups.computeIfAbsent(key, ignored -> new ArrayDeque<>()).addLast(index);
        }
    }

    /** 讨论最多有一个源位置，回复共用根批注的可见范围。@author WangYunL */
    static final class Placed {
        final WordCommentDefinitions.Discussion thread;
        final WordCommentAnchors.Point start;
        final WordCommentAnchors.Point end;

        private Placed(WordCommentDefinitions.Discussion thread, WordCommentAnchors.Range range) {
            this.thread = thread;
            start = range.start();
            end = range.end();
        }

        private String range() {
            String first = position(start);
            String last = position(end);
            return first.equals(last) ? first : first + "至" + last;
        }

        private static String position(WordCommentAnchors.Point point) {
            return "第 " + (point.paragraph + 1) + " 段第 " + (point.offset + 1) + " 个字符位置";
        }
    }

    /** 内容和锚点可分别变更，摘要仅在定位范围变化时显示两侧位置。@author WangYunL */
    static final class Change {
        final Placed original;
        final Placed revised;
        final String kind;
        private final boolean moved;

        private Change(Placed original, Placed revised, boolean moved, boolean changed) {
            this.original = original;
            this.revised = revised;
            this.moved = moved;
            kind = original == null ? "新增批注" : revised == null ? "移除批注" :
                moved ? changed ? "批注与位置变化" : "批注位置变化" : "批注变化";
        }

        String describe(boolean before) {
            Placed item = before ? original : revised;
            Placed other = before ? revised : original;
            if (item == null) {
                return "无批注";
            }
            String text = item.thread.describe(other == null ? null : other.thread);
            return moved ? item.range() + " · " + text : text;
        }
    }
}
