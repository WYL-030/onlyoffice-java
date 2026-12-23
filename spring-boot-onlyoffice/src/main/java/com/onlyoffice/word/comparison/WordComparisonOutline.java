package com.onlyoffice.word.comparison;

import com.onlyoffice.word.xml.WordFormattingStyles;
import com.onlyoffice.word.xml.WordMarkPart;
import com.onlyoffice.word.xml.WordNavigationBookmarks;
import com.onlyoffice.word.xml.WordOutlineHeadings;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiPredicate;

/** 从 Word 原始标题层级得到两侧大纲，复用正文书签并谨慎匹配同名章节。@author WangYunL */
final class WordComparisonOutline {
    private final List<Heading> headings = new ArrayList<>();
    private final Map<Integer, Heading> byParagraph = new HashMap<>(16);
    private final Map<String, List<Heading>> byTitle = new HashMap<>(16);

    WordComparisonOutline(WordMarkPart part, List<String> text, WordFormattingStyles styles, WordNavigationBookmarks books) {
        for (WordOutlineHeadings.Heading item : WordOutlineHeadings.read(part, text, styles)) {
            Heading heading = new Heading(item.paragraph, item.level, item.title, books.paragraph(item.paragraph));
            headings.add(heading);
            byParagraph.put(item.paragraph, heading);
            byTitle.computeIfAbsent(item.title, ignored -> new ArrayList<>()).add(heading);
        }
    }

    /** 重名标题优先用已有的双向正文匹配；仍无对应时只匹配两侧均唯一的同名标题。@author WangYunL */
    void pair(WordComparisonOutline revised, int[] correspondence, BiPredicate<Integer, Integer> retained) {
        for (Heading heading : headings) {
            Heading other = revised.byParagraph.get(correspondence[heading.paragraph]);
            if (other != null && heading.title.equals(other.title) && retained.test(heading.paragraph, other.paragraph)) {
                heading.pair(other);
            }
        }
        for (Heading heading : headings) {
            List<Heading> matches = revised.byTitle.get(heading.title);
            boolean unique = matches != null && matches.size() == 1 && byTitle.get(heading.title).size() == 1;
            if (unique) {
                heading.pair(matches.get(0));
            }
        }
    }

    void publish(ComparisonNavigation navigation, boolean original) {
        for (Heading heading : headings) {
            String left = original ? heading.bookmark : heading.peer;
            String right = original ? heading.peer : heading.bookmark;
            navigation.addHeading(original, heading.label(), heading.level, left, right);
        }
    }

    /** 以原位段落之前最后出现的标题作为直接章节，父级子树由大纲层级决定。@author WangYunL */
    String chapter(int paragraph) {
        int low = 0;
        int high = headings.size();
        while (low < high) {
            int middle = (low + high) >>> 1;
            if (headings.get(middle).paragraph <= paragraph) {
                low = middle + 1;
            } else {
                high = middle;
            }
        }
        return low == 0 ? null : headings.get(low - 1).bookmark;
    }

    /** 同名比较使用完整标题，页面显示使用裁剪过的 Unicode 文本。@author WangYunL */
    private static final class Heading {
        private final int paragraph;
        private final int level;
        private final String title;
        private final String bookmark;
        private String peer;

        private Heading(int paragraph, int level, String title, String bookmark) {
            this.paragraph = paragraph;
            this.level = level;
            this.title = title;
            this.bookmark = bookmark;
        }

        private void pair(Heading other) {
            if (peer == null && other.peer == null) {
                peer = other.bookmark;
                other.peer = bookmark;
            }
        }

        private String label() {
            return WordOutlineHeadings.label(title);
        }
    }
}
