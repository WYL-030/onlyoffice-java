package com.onlyoffice.word.comparison;

import com.onlyoffice.word.xml.WordFieldInstruction;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** 同段优先配对等价域，再核对相同位置或同类域，输出新增、删除与修改。@author WangYunL */
final class WordFieldComparison {
    private static final int ABSENT = -1;
    private static final int CAPACITY = 16;

    private WordFieldComparison() {
    }

    static List<Change> compare(List<WordFieldInstruction> oldFields, List<WordFieldInstruction> newFields,
                                List<String> originalText, List<String> revisedText, int[] oldMatches, int[] newMatches) {
        if (oldFields.isEmpty() && newFields.isEmpty()) {
            return Collections.emptyList();
        }
        Map<Integer, List<WordFieldInstruction>> original = group(oldFields);
        Map<Integer, List<WordFieldInstruction>> revised = group(newFields);
        int[] pairs = WordComparisonParagraphPairs.match(originalText, revisedText, oldMatches, newMatches);
        List<Change> changes = new ArrayList<>();
        original.forEach((index, fields) -> comparePair(fields, revised.remove(pairs[index]), changes));
        revised.values().forEach(fields -> fields.forEach(field -> changes.add(new Change(null, field))));
        changes.sort(Comparator.comparingInt(change -> change.original == null ? change.revised.paragraph : change.original.paragraph));
        return changes;
    }

    private static Map<Integer, List<WordFieldInstruction>> group(List<WordFieldInstruction> fields) {
        Map<Integer, List<WordFieldInstruction>> output = new LinkedHashMap<>(CAPACITY);
        fields.forEach(field -> output.computeIfAbsent(field.paragraph, key -> new ArrayList<>()).add(field));
        return output;
    }

    private static void comparePair(List<WordFieldInstruction> left, List<WordFieldInstruction> right, List<Change> changes) {
        if (right == null) {
            left.forEach(field -> changes.add(new Change(field, null)));
            return;
        }
        int[] matches = new int[left.size()];
        Arrays.fill(matches, ABSENT);
        boolean[] used = new boolean[right.size()];
        pairFields(left, right, matches, used, WordFieldInstruction::identity);
        pairFields(left, right, matches, used, field -> position(field) + "\0" + field.type);
        pairFields(left, right, matches, used, WordFieldComparison::position);
        pairFields(left, right, matches, used, field -> field.depth + "\0" + field.type);
        for (int i = 0; i < left.size(); i++) {
            WordFieldInstruction before = left.get(i);
            WordFieldInstruction after = matches[i] < 0 ? null : right.get(matches[i]);
            if (after == null || !before.same(after)) {
                changes.add(new Change(before, after));
            }
        }
        for (int i = 0; i < right.size(); i++) {
            if (!used[i]) {
                changes.add(new Change(null, right.get(i)));
            }
        }
    }

    private static String position(WordFieldInstruction field) {
        return field.depth + "\0" + field.offset;
    }

    private static void pairFields(List<WordFieldInstruction> left, List<WordFieldInstruction> right, int[] matches,
                                   boolean[] used, Function<WordFieldInstruction, String> key) {
        Map<String, Deque<Integer>> indexed = new HashMap<>(CAPACITY);
        for (int i = 0; i < right.size(); i++) {
            if (!used[i]) {
                indexed.computeIfAbsent(key.apply(right.get(i)), value -> new ArrayDeque<>()).add(i);
            }
        }
        for (int i = 0; i < left.size(); i++) {
            if (matches[i] >= 0) {
                continue;
            }
            Deque<Integer> possible = indexed.get(key.apply(left.get(i)));
            if (possible != null && !possible.isEmpty()) {
                int j = possible.removeFirst();
                matches[i] = j;
                used[j] = true;
            }
        }
    }

    /** 一条域差异保留两侧实际定义，缺失侧由导航使用对照段落回退。@author WangYunL */
    static final class Change {
        final WordFieldInstruction original;
        final WordFieldInstruction revised;

        Change(WordFieldInstruction original, WordFieldInstruction revised) {
            this.original = original;
            this.revised = revised;
        }
    }
}
