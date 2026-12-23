package com.onlyoffice.word.comparison;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 为域和内容控件复用原位对照的双向段落关系及空段位置。@author WangYunL */
final class WordComparisonParagraphPairs {
    private static final int ABSENT = -1;
    private static final int CAPACITY = 16;

    private WordComparisonParagraphPairs() {
    }

    static int[] match(List<String> before, List<String> after, int[] left, int[] right) {
        int[] paired = new int[before.size()];
        boolean[] used = new boolean[after.size()];
        boolean identicalText = before.equals(after);
        for (int i = 0; i < paired.length; i++) {
            int j = left[i];
            if (identicalText) {
                paired[i] = i;
            } else {
                paired[i] = j >= 0 && right[j] == i ? j : ABSENT;
            }
            if (paired[i] >= 0) {
                used[paired[i]] = true;
            }
        }
        if (!identicalText) {
            pairEmptyGaps(before, after, paired, used);
            pairUniqueText(before, after, paired, used);
        }
        return paired;
    }

    /** 已知正文边界之间等长的空白段可保留只有控件或域标记的位置。@author WangYunL */
    private static void pairEmptyGaps(List<String> before, List<String> after, int[] paired, boolean[] used) {
        int previous = ABSENT;
        int otherPrevious = ABSENT;
        for (int index = 0; index <= paired.length; index++) {
            int target = index == paired.length ? after.size() : paired[index];
            if (target < 0) {
                continue;
            }
            if (index - previous == target - otherPrevious) {
                for (int p = previous + 1; p < index; p++) {
                    int q = otherPrevious + p - previous;
                    if (!used[q] && before.get(p).trim().isEmpty() && after.get(q).trim().isEmpty()) {
                        paired[p] = q;
                        used[q] = true;
                    }
                }
            }
            previous = index;
            otherPrevious = target;
        }
    }

    /** 移动后的唯一同文段落继续按同一位置的配置核对。@author WangYunL */
    private static void pairUniqueText(List<String> before, List<String> after, int[] paired, boolean[] used) {
        Map<String, Integer> left = uniqueText(before);
        Map<String, Integer> right = uniqueText(after);
        left.forEach((text, i) -> {
            int j = right.getOrDefault(text, ABSENT);
            if (i >= 0 && j >= 0 && paired[i] < 0 && !used[j]) {
                paired[i] = j;
                used[j] = true;
            }
        });
    }

    private static Map<String, Integer> uniqueText(List<String> text) {
        Map<String, Integer> index = new HashMap<>(CAPACITY);
        for (int i = 0; i < text.size(); i++) {
            String value = text.get(i);
            if (!value.isEmpty()) {
                index.merge(value, i, (first, second) -> ABSENT);
            }
        }
        return index;
    }
}
