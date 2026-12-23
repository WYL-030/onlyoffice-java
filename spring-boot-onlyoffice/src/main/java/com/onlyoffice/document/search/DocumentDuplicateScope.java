package com.onlyoffice.document.search;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.folder.LibraryFolderRequests;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/** 重复检查范围与内容摘要独立校验，空请求沿用整库检查。@author WangYunL */
final class DocumentDuplicateScope {
    private static final int MIN_FILES = 2;
    private static final int MAX_FILES = 20;
    final String folderId;
    final boolean includeChildren;
    final Set<String> fileIds;

    private DocumentDuplicateScope(String folderId, boolean includeChildren, Set<String> fileIds) {
        this.folderId = folderId;
        this.includeChildren = includeChildren;
        this.fileIds = fileIds;
    }

    static DocumentDuplicateScope read(JsonNode request) {
        if (request == null || request.isNull()) {
            return all();
        }
        if (!request.isObject()) {
            throw invalid("重复文件检查范围无效");
        }
        switch (request.path("scope").asText("all")) {
            case "all":
                return all();
            case "folder":
                JsonNode children = request.path("includeChildren");
                if (!children.isMissingNode() && !children.isBoolean()) {
                    throw invalid("包含子文件夹参数无效");
                }
                return new DocumentDuplicateScope(LibraryFolderRequests.folder(request.path("folderId")),
                    children.asBoolean(false), Collections.emptySet());
            case "selected":
                return new DocumentDuplicateScope(null, false, selected(request.path("fileIds")));
            default:
                throw invalid("重复文件检查范围无效");
        }
    }

    private static DocumentDuplicateScope all() {
        return new DocumentDuplicateScope(null, false, Collections.emptySet());
    }

    private static Set<String> selected(JsonNode node) {
        if (!node.isArray() || node.size() < MIN_FILES || node.size() > MAX_FILES) {
            throw invalid("请选择 2 至 20 个可检查的文件");
        }
        Set<String> ids = new LinkedHashSet<>();
        for (JsonNode item : node) {
            String id = LibraryFolderRequests.uuid(item.asText(""));
            if (!ids.add(id)) {
                throw invalid("选择的文件标识不能重复");
            }
        }
        return ids;
    }

    private static ResponseStatusException invalid(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }
}
