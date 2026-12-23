package com.onlyoffice.word.inspection;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.word.comparison.ComparisonNavigation;
import com.onlyoffice.word.comparison.WordTextStatisticsComparison;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 按双向大纲书签建立可导出的章节范围，只接受本次比较中的选项。@author WangYunL */
final class WordChapterStatisticsRows {
    private static final String ORIGINAL_BOOKMARK = "originalBookmark";
    private static final String REVISED_BOOKMARK = "revisedBookmark";

    private WordChapterStatisticsRows() {
    }

    static List<Entry> select(WordTextStatisticsComparison statistics, ComparisonNavigation manifest, JsonNode selection) {
        Map<String, List<Map<String, Object>>> outline = manifest.getOutline();
        List<WordTextStatisticsComparison.Chapter> originals = statistics.getOriginalChapters();
        List<WordTextStatisticsComparison.Chapter> revisions = statistics.getRevisedChapters();
        List<Map<String, Object>> left = outline.get("original");
        List<Map<String, Object>> right = outline.get("revised");
        requireOutline(originals, left);
        requireOutline(revisions, right);
        Map<Integer, Entry> available = pair(originals, revisions, left, right);
        if (available.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "当前比较没有可导出的章节");
        }
        if (selection.isMissingNode()) {
            return new ArrayList<>(available.values());
        }
        return orderedSelection(available, selection);
    }

    private static List<Entry> orderedSelection(Map<Integer, Entry> available, JsonNode selection) {
        if (!selection.isArray() || selection.isEmpty() || selection.size() > available.size()) {
            throw invalidSelection();
        }
        List<Entry> result = new ArrayList<>(selection.size());
        Set<Integer> seen = new HashSet<>(selection.size());
        for (JsonNode value : selection) {
            if (!value.isIntegralNumber() || !value.canConvertToInt()) {
                throw invalidSelection();
            }
            int id = value.intValue();
            Entry entry = available.get(id);
            if (entry == null || !seen.add(id)) {
                throw invalidSelection();
            }
            result.add(entry);
        }
        return result;
    }

    private static ResponseStatusException invalidSelection() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "章节选择与当前比较不一致");
    }

    private static void requireOutline(List<WordTextStatisticsComparison.Chapter> chapters, List<Map<String, Object>> headings) {
        if (chapters.size() != headings.size()) {
            throw outdatedOutline();
        }
        for (int index = 0; index < chapters.size(); index++) {
            WordTextStatisticsComparison.Chapter chapter = chapters.get(index);
            Map<String, Object> heading = headings.get(index);
            if (!chapter.title.equals(heading.get("title")) || !Integer.valueOf(chapter.level).equals(heading.get("level"))) {
                throw outdatedOutline();
            }
        }
    }

    private static ResponseStatusException outdatedOutline() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "章节与当前大纲不一致，请重新建立比较");
    }

    private static Map<Integer, Entry> pair(List<WordTextStatisticsComparison.Chapter> originals,
                                            List<WordTextStatisticsComparison.Chapter> revisions,
                                            List<Map<String, Object>> left, List<Map<String, Object>> right) {
        Map<Object, Integer> byBookmark = new HashMap<>(right.size());
        for (int index = 0; index < right.size(); index++) {
            byBookmark.put(right.get(index).get(REVISED_BOOKMARK), index);
        }
        Set<Integer> used = new HashSet<>(right.size());
        Map<Integer, Entry> result = new LinkedHashMap<>(left.size() + right.size());
        for (int index = 0; index < left.size(); index++) {
            Map<String, Object> heading = left.get(index);
            Object bookmark = heading.get(ORIGINAL_BOOKMARK);
            Object peer = heading.get(REVISED_BOOKMARK);
            Integer matched = byBookmark.get(peer);
            WordTextStatisticsComparison.Chapter revised = null;
            if (bookmark != null && peer != null && matched != null
                && bookmark.equals(right.get(matched).get(ORIGINAL_BOOKMARK)) && used.add(matched)) {
                revised = revisions.get(matched);
            }
            result.put(index + 1, new Entry(originals.get(index), revised));
        }
        for (int index = 0; index < right.size(); index++) {
            if (!used.contains(index)) {
                result.put(-(index + 1), new Entry(null, revisions.get(index)));
            }
        }
        return result;
    }

    /** 一行只包含经校验的同一对快照中的章节。@author WangYunL */
    static final class Entry {
        final WordTextStatisticsComparison.Chapter original;
        final WordTextStatisticsComparison.Chapter revised;

        private Entry(WordTextStatisticsComparison.Chapter original, WordTextStatisticsComparison.Chapter revised) {
            this.original = original;
            this.revised = revised;
        }
    }
}
