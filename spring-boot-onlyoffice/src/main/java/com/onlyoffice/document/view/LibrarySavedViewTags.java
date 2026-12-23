package com.onlyoffice.document.view;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.storage.LocalDocumentStore;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** 校验常用视图的标签组合，同时接受原来单个标签的配置。@author WangYunL */
final class LibrarySavedViewTags {
    private static final int MAX_TAGS = 20;
    private static final String ALL = "all";
    private static final String ANY = "any";
    private static final String UNTAGGED = "untagged";
    final String mode;
    final List<String> ids;

    private LibrarySavedViewTags(String mode, List<String> ids) {
        this.mode = mode;
        this.ids = ids;
    }

    static LibrarySavedViewTags read(JsonNode settings) {
        JsonNode source = settings.path("tags");
        if (source.isMissingNode()) {
            JsonNode legacy = settings.path("tag");
            String id = legacy.isMissingNode() ? "" : LibrarySavedViewSettings.text(legacy, 36);
            if (!id.isEmpty() && !LocalDocumentStore.validId(id)) {
                throw invalid();
            }
            return new LibrarySavedViewTags(ALL, id.isEmpty() ? Collections.emptyList() : Collections.singletonList(id));
        }
        String mode = mode(settings.path("tagMode"));
        if (!source.isArray() || source.size() > MAX_TAGS) {
            throw invalid();
        }
        if (UNTAGGED.equals(mode) && !source.isEmpty()) {
            throw invalid();
        }
        Set<String> ids = new LinkedHashSet<>(source.size());
        for (JsonNode entry : source) {
            String id = entry.asText("");
            if (!entry.isTextual() || !LocalDocumentStore.validId(id) || !ids.add(id)) {
                throw invalid();
            }
        }
        return new LibrarySavedViewTags(mode, new ArrayList<>(ids));
    }

    private static String mode(JsonNode source) {
        if (source.isMissingNode()) {
            return ALL;
        }
        String value = source.asText("");
        if (!ALL.equals(value) && !ANY.equals(value) && !UNTAGGED.equals(value)) {
            throw invalid();
        }
        return value;
    }

    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "标签筛选条件无效，最多选择 20 个不同的标签");
    }
}
