package com.onlyoffice.word.review;

import java.util.LinkedHashMap;
import java.util.Map;

/** 汇总原包内的审阅标记，并保存下载时用于核验的文档版本。@author WangYunL */
public final class WordReviewSummary {
    public String revision;
    public int revisionMarks;
    public int comments;
    public boolean tracking;
    public boolean protectedReview;
    public final Map<String, Integer> revisionLocations = new LinkedHashMap<>();
    int commentAnchors;
    boolean residualRevisionMarkup;

    void revisionMark(String location) {
        revisionMarks++;
        revisionLocations.merge(location, 1, Integer::sum);
    }

    boolean hasRevisions() {
        return revisionMarks > 0 || residualRevisionMarkup;
    }

    boolean hasComments() {
        return comments > 0 || commentAnchors > 0;
    }
}
