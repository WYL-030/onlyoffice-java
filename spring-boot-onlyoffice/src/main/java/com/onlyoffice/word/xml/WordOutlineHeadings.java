package com.onlyoffice.word.xml;

import com.fasterxml.jackson.annotation.JsonIgnore;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** 大纲和双栏比较共用正文标题、层级和文本规则。@author WangYunL */
public final class WordOutlineHeadings {
    private static final Pattern SPACES = Pattern.compile("\\s+", Pattern.UNICODE_CHARACTER_CLASS);
    private static final int MAX_TITLE = 240;

    private WordOutlineHeadings() {
    }

    public static List<Heading> read(WordMarkPart part, List<String> text, WordFormattingStyles styles) {
        List<Heading> result = new ArrayList<>();
        for (int index = 0; index < text.size(); index++) {
            if (text.get(index).isEmpty() || !part.ordinaryBodyParagraph(index)) {
                continue;
            }
            int level = styles.outlineLevel(part.paragraphElement(index));
            if (level > 0) {
                String title = SPACES.matcher(text.get(index)).replaceAll(" ").trim();
                if (!title.isEmpty()) {
                    result.add(new Heading(index, level, title));
                }
            }
        }
        return result;
    }

    /** 每章的结束位置是下一处同级或更高层标题，等于标题数时延伸至文末。@author WangYunL */
    public static int[] chapterEnds(List<Heading> headings) {
        int size = headings.size();
        int[] ends = new int[size];
        for (int index = size - 1; index >= 0; index--) {
            int level = headings.get(index).level;
            int next = index + 1;
            while (next < size && headings.get(next).level > level) {
                next = ends[next];
            }
            ends[index] = next;
        }
        return ends;
    }

    /** 显示截断不拆开 Unicode 字符。@author WangYunL */
    public static String label(String title) {
        return title.codePointCount(0, title.length()) > MAX_TITLE
            ? title.substring(0, title.offsetByCodePoints(0, MAX_TITLE)) + "…" : title;
    }

    /** 完整标题用于两侧匹配，预览只显示有界文本。@author WangYunL */
    public static final class Heading {
        /** 标题所在的段落序号，仅供内部处理，不写入 JSON。@author WangYunL 2026-12-23 */
        @JsonIgnore
        public final int paragraph;
        @JsonIgnore
        public final int level;
        @JsonIgnore
        public final String title;

        Heading(int paragraph, int level, String title) {
            this.paragraph = paragraph;
            this.level = level;
            this.title = title;
        }
    }
}
