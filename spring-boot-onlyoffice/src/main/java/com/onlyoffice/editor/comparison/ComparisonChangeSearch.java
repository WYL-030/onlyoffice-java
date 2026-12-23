package com.onlyoffice.editor.comparison;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.word.comparison.ComparisonNavigation;
import com.onlyoffice.word.comparison.ComparisonSearchWindow;
import com.onlyoffice.word.comparison.ComparisonTextContext;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** 在已授权的完整改动里查找，按清单编号返回各侧命中片段。@author WangYunL */
final class ComparisonChangeSearch {
    private static final String ORIGINAL = "original";
    private static final String REVISED = "revised";
    private static final String BOTH = "both";

    private ComparisonChangeSearch() {
    }

    static Map<String, Map<String, ComparisonSearchWindow>> find(ComparisonNavigation manifest, JsonNode request) {
        List<Pattern> terms = ComparisonChangeQuery.read(request);
        String side = request.path("side").asText("");
        boolean searchOriginal = ORIGINAL.equals(side) || BOTH.equals(side);
        boolean searchRevised = REVISED.equals(side) || BOTH.equals(side);
        if (!searchOriginal && !searchRevised) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择原稿、新版或两侧改动");
        }
        Map<String, Map<String, ComparisonSearchWindow>> result = new LinkedHashMap<>(16);
        for (Map<String, String> entry : manifest.getChanges()) {
            String id = entry.get("id");
            Map<String, ComparisonSearchWindow> hits = findEntry(manifest.context(id), entry, terms, searchOriginal, searchRevised);
            if (!hits.isEmpty()) {
                result.put(id, hits);
            }
        }
        return result;
    }

    /** 全部词必须出现在同一处差异的选定来源中，两侧搜索允许分散在前后两份文档。@author WangYunL */
    private static Map<String, ComparisonSearchWindow> findEntry(ComparisonTextContext context, Map<String, String> entry,
                                                                 List<Pattern> terms, boolean searchOriginal, boolean searchRevised) {
        List<ComparisonSearchWindow> originalMatches = new ArrayList<>();
        List<ComparisonSearchWindow> revisedMatches = new ArrayList<>();
        for (Pattern term : terms) {
            ComparisonSearchWindow before = searchOriginal ? match(context, true, entry, term) : null;
            ComparisonSearchWindow after = searchRevised ? match(context, false, entry, term) : null;
            if (before == null && after == null) {
                return Collections.emptyMap();
            }
            if (before != null) {
                originalMatches.add(before);
            }
            if (after != null) {
                revisedMatches.add(after);
            }
        }
        Map<String, ComparisonSearchWindow> hits = new LinkedHashMap<>(4);
        if (!originalMatches.isEmpty()) {
            hits.put(ORIGINAL, ComparisonSearchWindow.combine(originalMatches));
        }
        if (!revisedMatches.isEmpty()) {
            hits.put(REVISED, ComparisonSearchWindow.combine(revisedMatches));
        }
        return hits;
    }

    private static ComparisonSearchWindow match(ComparisonTextContext context, boolean original, Map<String, String> entry, Pattern phrase) {
        return context == null ? ComparisonSearchWindow.first(phrase, entry.get(original ? "before" : "after")) : context.search(original, phrase);
    }
}
