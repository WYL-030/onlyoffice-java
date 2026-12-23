package com.onlyoffice.word.review;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** 两个清稿入口共用修订与批注处理选项。@author WangYunL */
public final class WordReviewCleanOptions {
    private static final String ACCEPT = "accept";
    private static final String REJECT = "reject";
    final boolean accept;
    final boolean removeComments;

    private WordReviewCleanOptions(boolean accept, boolean removeComments) {
        this.accept = accept;
        this.removeComments = removeComments;
    }

    public static WordReviewCleanOptions read(JsonNode request) {
        String action = request.path("action").asText();
        boolean accept = ACCEPT.equals(action);
        boolean knownAction = accept || REJECT.equals(action);
        JsonNode comments = request.path("removeComments");
        if (!knownAction || !comments.isBoolean()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择修订及批注处理方式");
        }
        return new WordReviewCleanOptions(accept, comments.asBoolean());
    }
}
