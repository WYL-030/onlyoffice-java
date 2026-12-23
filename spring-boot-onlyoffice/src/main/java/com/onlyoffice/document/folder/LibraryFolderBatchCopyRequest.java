package com.onlyoffice.document.folder;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.storage.LocalDocumentStore;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 在复制前验证整批请求形状，并保存用户确认过的原文件名。@author WangYunL */
final class LibraryFolderBatchCopyRequest {
    private static final int MAX_FILES = 20;
    final String operationId;
    final List<Source> files;

    LibraryFolderBatchCopyRequest(JsonNode request) {
        operationId = LibraryFolderRequests.uuid(request.path("operationId").asText());
        JsonNode entries = request.path("files");
        if (!entries.isArray() || entries.isEmpty() || entries.size() > MAX_FILES) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "批量复制需要选择 1 至 20 个文件");
        }
        files = new ArrayList<>(entries.size());
        Set<String> seen = new HashSet<>(entries.size());
        for (JsonNode entry : entries) {
            String id = LibraryFolderRequests.uuid(entry.path("id").asText());
            JsonNode name = entry.path("expectedName");
            if (!seen.add(id) || !name.isTextual() || name.asText().isEmpty()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "批量文件标识重复或缺少原文件名");
            }
            if (name.asText().length() > LocalDocumentStore.MAX_FILENAME_LENGTH) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "原文件名超过允许长度，请刷新文件库");
            }
            files.add(new Source(id, name.asText()));
        }
    }

    /** 单个来源保持确认时的标识和名称，提交顺序用于对应处理结果。@author WangYunL */
    static final class Source {
        final String id;
        final String name;

        private Source(String id, String name) {
            this.id = id;
            this.name = name;
        }
    }
}
