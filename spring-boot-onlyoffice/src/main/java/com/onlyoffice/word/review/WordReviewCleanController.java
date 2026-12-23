package com.onlyoffice.word.review;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.report.ReportDocumentAccess;
import com.onlyoffice.security.SessionIdentity;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import javax.servlet.http.HttpServletResponse;

/** 提供已授权的单份 DOCX 审阅检查与独立清稿下载。@author WangYunL */
@RestController
@RequestMapping("/api/documents/{id:[0-9a-f-]{36}}/review-clean")
class WordReviewCleanController {
    private final LocalDocumentStore store;
    private final ReportDocumentAccess reports;
    private final WordReviewCleanService cleaner;

    WordReviewCleanController(LocalDocumentStore store, ReportDocumentAccess reports, WordReviewCleanService cleaner) {
        this.store = store;
        this.reports = reports;
        this.cleaner = cleaner;
    }

    @GetMapping
    ResponseEntity<WordReviewSummary> inspect(@PathVariable("id") String id) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(cleaner.inspect(source(id)));
    }

    @PostMapping
    void download(@PathVariable("id") String id, @RequestBody JsonNode request, HttpServletResponse response) throws IOException {
        cleaner.download(source(id), request, response);
    }

    private LocalDocumentStore.Document source(String id) throws IOException {
        LocalDocumentStore.Document file = store.require(id);
        SessionIdentity.requireRead(reports, id, file.isInternal());
        if (file.format() != DocumentFormat.DOCX) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Word 清稿支持 DOCX 文件");
        }
        return file;
    }
}
