package com.onlyoffice.word.inspection;

import com.onlyoffice.word.xml.WordOutlineHeadings;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 按正文可见文字投影计算全文、直属章节及子章节汇总。@author WangYunL */
public final class WordTextStatistics {
    public final Counts total;
    public final Counts leadIn;
    public final Map<Integer, Counts> chapters;
    public final Map<Integer, Counts> chaptersWithSubsections;

    private WordTextStatistics(Counts total, Counts leadIn, Map<Integer, Counts> chapters, Map<Integer, Counts> chaptersWithSubsections) {
        this.total = total;
        this.leadIn = leadIn;
        this.chapters = chapters;
        this.chaptersWithSubsections = chaptersWithSubsections;
    }

    public static WordTextStatistics read(List<String> paragraphs, List<WordOutlineHeadings.Heading> headings) {
        Counts total = new Counts();
        List<Counts> starts = new ArrayList<>(headings.size() + 1);
        int headingIndex = 0;
        for (int index = 0; index < paragraphs.size(); index++) {
            if (headingIndex < headings.size() && headings.get(headingIndex).paragraph == index) {
                Counts prefix = new Counts();
                prefix.add(total);
                starts.add(prefix);
                headingIndex++;
            }
            total.add(count(paragraphs.get(index)));
        }
        starts.add(total);
        Counts leadIn = !headings.isEmpty() && headings.get(0).paragraph > 0 ? starts.get(0) : null;
        return sections(total, leadIn, starts, WordOutlineHeadings.chapterEnds(headings));
    }

    /** 对标题起点的累计计数求差，避免为各父章节反复扫描同一批段落。@author WangYunL */
    private static WordTextStatistics sections(Counts total, Counts leadIn, List<Counts> starts, int[] ends) {
        Map<Integer, Counts> chapters = new LinkedHashMap<>();
        Map<Integer, Counts> grouped = new LinkedHashMap<>();
        for (int index = 0; index < ends.length; index++) {
            Counts start = starts.get(index);
            Counts direct = starts.get(index + 1).minus(start);
            chapters.put(index + 1, direct);
            grouped.put(index + 1, ends[index] == index + 1 ? direct : starts.get(ends[index]).minus(start));
        }
        return new WordTextStatistics(total, leadIn, chapters, grouped);
    }

    /** 统计 Unicode 码点。汉字逐个计数，连续的其他字母或数字计为一个词组。@author WangYunL */
    private static Counts count(String text) {
        Counts result = new Counts();
        boolean inWord = false;
        for (int offset = 0; offset < text.length();) {
            int point = text.codePointAt(offset);
            offset += Character.charCount(point);
            result.characters++;
            if (Character.isWhitespace(point) || Character.isSpaceChar(point)) {
                inWord = false;
                continue;
            }
            result.nonWhitespace++;
            if (Character.UnicodeScript.of(point) == Character.UnicodeScript.HAN) {
                result.hanCharacters++;
                inWord = false;
            } else if (Character.isLetterOrDigit(point)) {
                if (!inWord) {
                    result.otherWords++;
                }
                inWord = true;
            } else {
                int type = Character.getType(point);
                inWord = inWord && (type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK
                    || type == Character.ENCLOSING_MARK);
            }
        }
        result.textParagraphs = result.nonWhitespace > 0 ? 1 : 0;
        return result;
    }

    /** 提供可相加的正文统计值，段落边界不额外计入字符数。@author WangYunL */
    public static final class Counts {
        public int textParagraphs;
        public int characters;
        public int nonWhitespace;
        public int hanCharacters;
        public int otherWords;

        private void add(Counts counts) {
            textParagraphs += counts.textParagraphs;
            characters += counts.characters;
            nonWhitespace += counts.nonWhitespace;
            hanCharacters += counts.hanCharacters;
            otherWords += counts.otherWords;
        }

        private Counts minus(Counts earlier) {
            Counts difference = new Counts();
            difference.textParagraphs = textParagraphs - earlier.textParagraphs;
            difference.characters = characters - earlier.characters;
            difference.nonWhitespace = nonWhitespace - earlier.nonWhitespace;
            difference.hanCharacters = hanCharacters - earlier.hanCharacters;
            difference.otherWords = otherWords - earlier.otherWords;
            return difference;
        }
    }
}
