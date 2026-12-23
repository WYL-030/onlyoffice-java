package com.onlyoffice.word.comparison;

import com.onlyoffice.word.xml.WordComparisonScope;
import com.onlyoffice.word.xml.WordFormattingValues;
import com.onlyoffice.word.xml.WordMarkPart;
import com.onlyoffice.word.xml.WordSectionStories;

import org.w3c.dom.Document;
import org.w3c.dom.Element;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** 以匹配的正文段落配对节，识别页面设置变化与新增、移除的节。@author WangYunL */
final class WordPageLayoutComparison {
    private static final String SECTION = "sectPr";
    private static final int MISSING = -1;

    private WordPageLayoutComparison() {
    }

    static void publish(WordMarkPart oldPart, WordMarkPart newPart, WordNavigationStory story, ComparisonNavigation output) {
        List<Section> before = sections(oldPart);
        List<Section> after = sections(newPart);
        List<Pair> pairs = align(before, after, newPart.paragraphCount(), story.correspondence(), story.revisedCorrespondence());
        for (int i = 0; i < pairs.size(); i++) {
            Pair pair = pairs.get(i);
            if (pair.original < 0 || pair.revised < 0) {
                unpaired(before, after, pairs, i, story, output);
            } else {
                change(before.get(pair.original), after.get(pair.revised), story, output);
            }
        }
    }

    private static List<Section> sections(WordMarkPart part) {
        List<Section> result = new ArrayList<>();
        int size = part.paragraphCount();
        int start = 0;
        for (int i = 0; i < size; i++) {
            Element props = WordFormattingValues.child(part.paragraphElement(i), "pPr");
            Element boundary = WordFormattingValues.child(props, SECTION);
            if (boundary != null) {
                if (result.size() >= WordSectionStories.MAX_SECTIONS - 1) {
                    throw MarkedDocxPair.tooLarge();
                }
                result.add(new Section(result.size(), start, i + 1, start, boundary));
                start = i + 1;
            }
        }
        Document document = part.document();
        Element root = document == null ? null : document.getDocumentElement();
        Element body = WordFormattingValues.child(root, "body");
        result.add(new Section(result.size(), start, size, Math.min(start, size - 1), WordFormattingValues.child(body, SECTION)));
        return result;
    }

    /** 共同段落优先作对齐锚点，对应不足且节数一致的区间按顺序补齐。@author WangYunL */
    private static List<Pair> align(List<Section> before, List<Section> after, int newSize, int[] oldToNew, int[] newToOld) {
        int[] positions = new int[newSize];
        for (Section item : after) {
            Arrays.fill(positions, item.start, item.end, item.number);
        }
        List<Pair> pairs = new ArrayList<>(Math.max(before.size(), after.size()));
        int from = 0;
        int to = 0;
        int[] votes = new int[after.size()];
        for (Section section : before) {
            int match = match(section, to, positions, votes, oldToNew, newToOld);
            if (match >= 0) {
                gap(pairs, from, section.number, to, match);
                pairs.add(new Pair(section.number, match));
                from = section.number + 1;
                to = match + 1;
            }
        }
        gap(pairs, from, before.size(), to, after.size());
        return pairs;
    }

    private static int match(Section section, int minimum, int[] positions, int[] votes, int[] oldToNew, int[] newToOld) {
        Arrays.fill(votes, 0);
        for (int p = section.start; p < section.end; p++) {
            int target = oldToNew[p];
            if (target >= 0 && newToOld[target] == p) {
                votes[positions[target]]++;
            }
        }
        int chosen = MISSING;
        int highest = 0;
        for (int i = minimum; i < votes.length; i++) {
            if (votes[i] > highest) {
                chosen = i;
                highest = votes[i];
            }
        }
        return chosen;
    }

    private static void gap(List<Pair> pairs, int oldStart, int oldEnd, int newStart, int newEnd) {
        if (oldEnd - oldStart == newEnd - newStart) {
            for (int i = 0; i < oldEnd - oldStart; i++) {
                pairs.add(new Pair(oldStart + i, newStart + i));
            }
        } else {
            for (int i = oldStart; i < oldEnd; i++) {
                pairs.add(new Pair(i, MISSING));
            }
            for (int j = newStart; j < newEnd; j++) {
                pairs.add(new Pair(MISSING, j));
            }
        }
    }

    private static void change(Section original, Section revised, WordNavigationStory story, ComparisonNavigation output) {
        WordFormattingValues.Delta delta = WordPageLayoutProperties.compare(original.properties, revised.properties);
        if (delta == null) {
            return;
        }
        String oldLabel = "第 " + (original.number + 1) + " 节";
        String label = original.number == revised.number ? oldLabel + "页面设置"
            : oldLabel + " → 第 " + (revised.number + 1) + " 节页面设置";
        add(output, story, label, delta.before, delta.after, original, revised);
    }

    /** 新增或移除的节保留自身起点，对侧使用相邻的已匹配节作为参照。@author WangYunL */
    private static void unpaired(List<Section> before, List<Section> after, List<Pair> pairs, int index,
                                 WordNavigationStory story, ComparisonNavigation output) {
        Pair pair = pairs.get(index);
        Pair nearby = nearby(pairs, index);
        if (pair.original < 0) {
            Section revised = after.get(pair.revised);
            Section reference = nearby == null ? before.get(Math.min(pair.revised, before.size() - 1)) : before.get(nearby.original);
            add(output, story, "新增第 " + (revised.number + 1) + " 节页面设置", "", WordPageLayoutProperties.summary(revised.properties),
                reference, revised);
        } else {
            Section original = before.get(pair.original);
            Section reference = nearby == null ? after.get(Math.min(pair.original, after.size() - 1)) : after.get(nearby.revised);
            add(output, story, "移除第 " + (original.number + 1) + " 节页面设置", WordPageLayoutProperties.summary(original.properties), "",
                original, reference);
        }
    }

    private static Pair nearby(List<Pair> pairs, int index) {
        for (int distance = 1; distance < pairs.size(); distance++) {
            int earlier = index - distance;
            int later = index + distance;
            if (earlier >= 0 && pairs.get(earlier).matched()) {
                return pairs.get(earlier);
            }
            if (later < pairs.size() && pairs.get(later).matched()) {
                return pairs.get(later);
            }
        }
        return null;
    }

    private static void add(ComparisonNavigation output, WordNavigationStory story, String label, String before, String after,
                            Section original, Section revised) {
        Map<String, String> entry = output.addChange(ComparisonNavigation.PAGE_LAYOUT, label, before, after,
            story.sectionBookmark(original.anchor, true), story.sectionBookmark(revised.anchor, false), null, null);
        // 单侧分节为空时，另一侧的参照书签仍可使用。@author WangYunL
        ComparisonNavigation.setOperation(entry, !before.isEmpty(), !after.isEmpty());
        ComparisonNavigation.addScopes(entry, before.isEmpty() ? null : WordComparisonScope.BODY,
            after.isEmpty() ? null : WordComparisonScope.BODY);
    }

    /** 一节的正文范围、定位段落及其声明的页面设置。@author WangYunL */
    private static final class Section {
        private final int number;
        private final int start;
        private final int end;
        private final int anchor;
        private final Map<String, String> properties;

        private Section(int number, int start, int end, int anchor, Element properties) {
            this.number = number;
            this.start = start;
            this.end = end;
            this.anchor = anchor;
            this.properties = WordPageLayoutProperties.read(properties);
        }
    }

    /** 两侧的节序号，缺失的一侧由相邻配对提供位置。@author WangYunL */
    private static final class Pair {
        private final int original;
        private final int revised;

        private Pair(int original, int revised) {
            this.original = original;
            this.revised = revised;
        }

        private boolean matched() {
            return original >= 0 && revised >= 0;
        }
    }
}
