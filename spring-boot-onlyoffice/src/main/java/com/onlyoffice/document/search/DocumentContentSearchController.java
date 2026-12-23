package com.onlyoffice.document.search;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.folder.LibraryFolderRequests;
import com.onlyoffice.document.folder.LibraryFolderStore;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.Collections;
import java.util.Map;

/** 正文关键词随已认证的请求体提交并沿用工作台 CSRF 校验。@author WangYunL */
@RestController
@RequestMapping("/api/documents/content-search")
class DocumentContentSearchController {
    private final DocumentContentSearch search;

    DocumentContentSearchController(DocumentContentSearch search) {
        this.search = search;
    }

    @PostMapping
    Map<String, Object> find(@RequestBody JsonNode request) throws IOException {
        JsonNode selected = request.path("folderId");
        JsonNode descendants = request.path("includeSubfolders");
        boolean invalidFolder = !selected.isMissingNode() && !selected.isTextual();
        boolean invalidDescendants = !descendants.isMissingNode() && !descendants.isBoolean();
        if (invalidFolder || invalidDescendants) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "检索目录或子目录选项无效");
        }
        String folder = selected.asText("");
        boolean includeSubfolders = descendants.asBoolean();
        if (!folder.isEmpty() && !LibraryFolderStore.ROOT.equals(folder)) {
            LibraryFolderRequests.uuid(folder);
        } else if (includeSubfolders) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请先选择要检索的共享文件夹");
        }
        return search.find(request.path("keyword").asText(""), request.path("format").asText("all"),
            request.path("after").asText(""), folder, includeSubfolders);
    }

    /** 缺少目录表时提示恢复目录服务，用户仍可另行发起全库检索。@author WangYunL */
    @ExceptionHandler(BadSqlGrammarException.class)
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    Map<String, String> unavailable() {
        return Collections.singletonMap("message", "共享文件夹暂不可用，可切换为整个文件库后重新搜索");
    }
}
