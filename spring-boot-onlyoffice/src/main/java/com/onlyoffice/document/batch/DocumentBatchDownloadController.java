package com.onlyoffice.document.batch;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.report.ReportDocumentAccess;
import com.onlyoffice.security.SessionIdentity;

import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import javax.servlet.http.HttpServletResponse;

/** 批量下载复用单文件读取授权，全部验证成功后才返回 ZIP 响应。@author WangYunL */
@RestController
@RequestMapping("/api/documents")
class DocumentBatchDownloadController {
    private static final int DOCUMENT_ID_LENGTH = 36;
    private final LocalDocumentStore store;
    private final ReportDocumentAccess access;
    private final DocumentBatchArchive archives;

    DocumentBatchDownloadController(LocalDocumentStore store, ReportDocumentAccess access, DocumentBatchArchive archives) {
        this.store = store;
        this.access = access;
        this.archives = archives;
    }

    @PostMapping("/download-zip")
    public void download(@RequestBody JsonNode request, HttpServletResponse response) throws IOException {
        JsonNode option = request.path("includeChecksums");
        if (!option.isMissingNode() && !option.isBoolean()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "校验清单设置无效");
        }
        boolean includeChecksums = option.asBoolean();
        List<LocalDocumentStore.Document> documents = new ArrayList<>();
        for (String id : fileIds(request)) {
            LocalDocumentStore.Document document = store.require(id);
            SessionIdentity.requireRead(access, id, document.isInternal());
            documents.add(document);
        }
        Path zip = archives.build(documents, includeChecksums);
        try {
            response.setContentType("application/zip");
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                .filename(includeChecksums ? "选中文档-含校验清单.zip" : "选中文档.zip", StandardCharsets.UTF_8).build().toString());
            response.setHeader(HttpHeaders.CACHE_CONTROL, CacheControl.noStore().getHeaderValue());
            response.setContentLengthLong(Files.size(zip));
            Files.copy(zip, response.getOutputStream());
        } finally {
            archives.remove(zip);
        }
    }

    /** 原顺序去重，并限制请求数量，避免反复读取同一个文件。@author WangYunL */
    private Set<String> fileIds(JsonNode request) {
        JsonNode selected = request.path("fileIds");
        if (!selected.isArray() || selected.size() == 0 || selected.size() > DocumentBatchArchive.MAX_FILES) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "每批下载需要选择 1 至 20 个文件");
        }
        Set<String> ids = new LinkedHashSet<>();
        for (JsonNode item : selected) {
            if (!item.isTextual() || item.asText().length() != DOCUMENT_ID_LENGTH) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "所选文件标识无效");
            }
            ids.add(item.asText());
        }
        return ids;
    }
}
