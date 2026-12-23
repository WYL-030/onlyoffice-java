package com.onlyoffice.document.share;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.storage.LocalDocumentStore;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashSet;
import java.util.Set;

/** 批量撤销以一组唯一的分享记录标识为输入。@author WangYunL */
final class DocumentShareBatchIds {
    private static final int LIMIT = 20;

    private DocumentShareBatchIds() {
    }

    static Set<String> read(JsonNode input) {
        if (!input.isArray() || input.isEmpty() || input.size() > LIMIT) {
            throw invalid();
        }
        Set<String> result = new LinkedHashSet<>();
        for (JsonNode item : input) {
            String id = item.asText("");
            if (!item.isTextual() || !LocalDocumentStore.validId(id) || !result.add(id)) {
                throw invalid();
            }
        }
        return result;
    }

    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择 1 至 20 条不同的分享记录");
    }
}
