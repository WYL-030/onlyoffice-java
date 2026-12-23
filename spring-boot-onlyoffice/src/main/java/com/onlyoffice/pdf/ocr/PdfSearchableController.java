package com.onlyoffice.pdf.ocr;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.storage.DocumentDigest;
import com.onlyoffice.document.storage.LocalDocumentStore;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.servlet.http.HttpServletResponse;

/** 提供 OCR 原始快照及将识别行保存为可搜索 PDF 的接口。@author WangYunL */
@RestController
@RequestMapping("/api/documents/{id}/searchable-pdf")
class PdfSearchableController {
    private final PdfSearchableCopy copies;

    PdfSearchableController(PdfSearchableCopy copies) {
        this.copies = copies;
    }

    @GetMapping("/source")
    void source(@PathVariable("id") String id, HttpServletResponse response) throws IOException {
        Path snapshot = copies.snapshot(id);
        try {
            response.setHeader("X-Office-Source-Digest", DocumentDigest.sha256(snapshot));
            response.setHeader(HttpHeaders.CACHE_CONTROL, CacheControl.noStore().getHeaderValue());
            response.setContentType(MediaType.APPLICATION_PDF_VALUE);
            response.setContentLengthLong(Files.size(snapshot));
            Files.copy(snapshot, response.getOutputStream());
        } finally {
            Files.deleteIfExists(snapshot);
        }
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    LocalDocumentStore.Document create(@PathVariable("id") String id, @RequestBody JsonNode request) throws IOException {
        return copies.create(id, request);
    }
}
