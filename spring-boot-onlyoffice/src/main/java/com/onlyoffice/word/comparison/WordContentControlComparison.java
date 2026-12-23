package com.onlyoffice.word.comparison;

import com.onlyoffice.word.comparison.WordContentControlPart.Control;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/** 已对应段落内优先核对实际位置，剩余的唯一标记可继续关联调序控件。@author WangYunL */
final class WordContentControlComparison {
    private static final int CAPACITY = 16;
    private final Map<Control, Control> pairs = new IdentityHashMap<>();
    private final Set<Control> pairedRevised = Collections.newSetFromMap(new IdentityHashMap<Control, Boolean>());

    static List<Change> compare(List<Control> original, List<Control> revised, List<String> oldText, List<String> newText,
                                int[] oldMatches, int[] newMatches) {
        if (original.isEmpty() && revised.isEmpty()) {
            return Collections.emptyList();
        }
        WordContentControlComparison matcher = new WordContentControlComparison();
        int[] paragraphs = WordComparisonParagraphPairs.match(oldText, newText, oldMatches, newMatches);
        Map<Integer, List<Control>> right = group(revised, matcher.pairedRevised);
        group(original, matcher.pairs.keySet()).forEach((paragraph, controls) -> {
            if (paragraph >= 0 && paragraphs[paragraph] >= 0) {
                matcher.pairParagraph(controls, right.get(paragraphs[paragraph]));
            }
        });
        matcher.pairTags(original, revised);
        return matcher.changes(original, revised);
    }

    private static Map<Integer, List<Control>> group(List<Control> controls, Set<Control> paired) {
        Map<Integer, List<Control>> groups = new LinkedHashMap<>(CAPACITY);
        for (Control control : controls) {
            if (!paired.contains(control)) {
                groups.computeIfAbsent(control.paragraph, key -> new ArrayList<>()).add(control);
            }
        }
        return groups;
    }

    private void pairTags(List<Control> original, List<Control> revised) {
        Map<String, Control> left = uniqueTags(original);
        Map<String, Control> right = uniqueTags(revised);
        left.forEach((tag, before) -> {
            Control after = right.get(tag);
            boolean unmatched = !pairs.containsKey(before) && !pairedRevised.contains(after);
            if (before != null && after != null && unmatched) {
                pair(before, after);
            }
        });
    }

    private static Map<String, Control> uniqueTags(List<Control> controls) {
        Map<String, Control> unique = new HashMap<>(CAPACITY);
        for (Control control : controls) {
            String tag = control.settings.tag;
            if (!tag.isEmpty()) {
                unique.put(tag, unique.containsKey(tag) ? null : control);
            }
        }
        return unique;
    }

    private void pairParagraph(List<Control> left, List<Control> right) {
        if (right == null) {
            return;
        }
        pairBy(left, right, control -> control.settings.values);
        pairBy(left, right, control -> identity(control, control.settings.tag));
        pairBy(left, right, control -> position(control) + "\0" + control.settings.kind);
        pairBy(left, right, WordContentControlComparison::position);
        pairBy(left, right, control -> identity(control, control.settings.title));
    }

    private static String position(Control control) {
        return control.depth + "\0" + control.offset;
    }

    private static String identity(Control control, String text) {
        return text.isEmpty() ? null : control.depth + "\0" + text;
    }

    private void pairBy(List<Control> left, List<Control> right, Function<Control, ?> key) {
        Map<Object, Deque<Control>> available = new HashMap<>(CAPACITY);
        for (Control item : right) {
            if (!pairedRevised.contains(item)) {
                Object value = key.apply(item);
                if (value != null) {
                    available.computeIfAbsent(value, id -> new ArrayDeque<>()).add(item);
                }
            }
        }
        for (Control item : left) {
            if (pairs.containsKey(item)) {
                continue;
            }
            Deque<Control> candidates = available.get(key.apply(item));
            if (candidates != null && !candidates.isEmpty()) {
                pair(item, candidates.removeFirst());
            }
        }
    }

    private void pair(Control original, Control revised) {
        pairs.put(original, revised);
        pairedRevised.add(revised);
    }

    private List<Change> changes(List<Control> original, List<Control> revised) {
        List<Change> output = new ArrayList<>();
        for (Control control : original) {
            Control after = pairs.get(control);
            if (after == null || !control.settings.values.equals(after.settings.values)) {
                output.add(new Change(control, after));
            }
        }
        for (Control control : revised) {
            if (!pairedRevised.contains(control)) {
                output.add(new Change(null, control));
            }
        }
        return output;
    }

    /** 每条差异保留两侧真实控件对象，新增和删除的一侧为空。@author WangYunL */
    static final class Change {
        final Control original;
        final Control revised;

        Change(Control original, Control revised) {
            this.original = original;
            this.revised = revised;
        }
    }
}
