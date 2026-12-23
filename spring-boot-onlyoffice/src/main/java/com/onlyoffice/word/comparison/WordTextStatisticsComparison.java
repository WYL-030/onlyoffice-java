package com.onlyoffice.word.comparison;

import com.onlyoffice.word.inspection.WordTextStatistics;
import com.onlyoffice.word.xml.WordInspectionXml;
import com.onlyoffice.word.xml.WordMarkPart;
import com.onlyoffice.word.xml.WordOutlineHeadings;

import org.apache.poi.openxml4j.util.ZipSecureFile;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** 读取会话原件快照，按相同口径返回正文总量和各自的章节统计。@author WangYunL */
public final class WordTextStatisticsComparison {
    private final Side original;
    private final Side revised;

    private WordTextStatisticsComparison(Side original, Side revised) {
        this.original = original;
        this.revised = revised;
    }

    public static WordTextStatisticsComparison compare(Path original, Path revised) throws IOException {
        return new WordTextStatisticsComparison(read(original), read(revised));
    }

    private static Side read(Path snapshot) throws IOException {
        try (ZipSecureFile zip = new ZipSecureFile(snapshot.toFile())) {
            WordMarkPart body = new WordMarkPart(WordInspectionXml.body(zip));
            List<String> text = body.texts();
            List<WordOutlineHeadings.Heading> headings = WordOutlineHeadings.read(body, text, WordInspectionXml.styles(zip));
            return new Side(headings, WordTextStatistics.read(text, headings));
        }
    }

    public WordTextStatistics.Counts getOriginal() {
        return original.total;
    }

    public WordTextStatistics.Counts getRevised() {
        return revised.total;
    }

    public List<Chapter> getOriginalChapters() {
        return original.chapters;
    }

    public List<Chapter> getRevisedChapters() {
        return revised.chapters;
    }

    /** 阶层、标题序号与当前快照的正文大纲一致。@author WangYunL */
    public static final class Chapter {
        public final int number;
        public final int level;
        public final String title;
        public final WordTextStatistics.Counts direct;
        public final WordTextStatistics.Counts withSubsections;

        private Chapter(int number, WordOutlineHeadings.Heading heading, WordTextStatistics statistics) {
            this.number = number;
            this.level = heading.level;
            this.title = WordOutlineHeadings.label(heading.title);
            this.direct = statistics.chapters.get(number);
            this.withSubsections = statistics.chaptersWithSubsections.get(number);
        }
    }

    /** 每侧标题按原有文档顺序列出，保留原文件的标题序号。@author WangYunL */
    private static final class Side {
        private final WordTextStatistics.Counts total;
        private final List<Chapter> chapters;

        private Side(List<WordOutlineHeadings.Heading> headings, WordTextStatistics statistics) {
            total = statistics.total;
            chapters = new ArrayList<>(headings.size());
            for (int index = 0; index < headings.size(); index++) {
                chapters.add(new Chapter(index + 1, headings.get(index), statistics));
            }
        }
    }
}
