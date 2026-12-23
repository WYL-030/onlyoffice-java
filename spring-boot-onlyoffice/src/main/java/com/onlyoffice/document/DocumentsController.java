package com.onlyoffice.document;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.folder.LibraryFolderIntakeService;
import com.onlyoffice.document.storage.BlankOfficeFiles;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.report.ReportDocumentAccess;
import com.onlyoffice.security.SessionIdentity;
import com.onlyoffice.web.DownloadResponses;
import com.onlyoffice.word.creation.MarkdownWordRequest;

import org.springframework.core.io.FileSystemResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

/** 文档库 HTTP 接口与文件流响应。@author WangYunL */
@RestController
@RequestMapping("/api/documents")
class DocumentsController {
    private final LocalDocumentStore store;
    private final ReportDocumentAccess reportAccess;
    private final BlankOfficeFiles blanks;
    private final DocumentLibraryQuery library;
    private final LibraryFolderIntakeService intake;

    DocumentsController(LocalDocumentStore store, ReportDocumentAccess reportAccess, BlankOfficeFiles blanks,
                        DocumentLibraryQuery library, LibraryFolderIntakeService intake) {
        this.store = store;
        this.reportAccess = reportAccess;
        this.blanks = blanks;
        this.library = library;
        this.intake = intake;
    }

    @GetMapping
    public List<DocumentLibraryQuery.Entry> list() throws IOException {
        return library.entries();
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<LocalDocumentStore.Document> upload(@RequestParam("file") MultipartFile file) throws IOException {
        try (InputStream input = file.getInputStream()) {
            return ResponseEntity.status(HttpStatus.CREATED).body(store.upload(file.getOriginalFilename(), input));
        }
    }

    /** 新建入口与上传分开收参，产物在同一文件库可查看、编辑和下载。@author WangYunL */
    @PostMapping(value = "/blank", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<LocalDocumentStore.Document> createBlank(@RequestBody JsonNode request) throws IOException {
        return ResponseEntity.status(HttpStatus.CREATED).body(blanks.create(
            request.path("name").asText(""), request.path("fileType").asText("")));
    }

    /** 从 Markdown 生成可直接用 ONLYOFFICE 编辑的普通 DOCX。@author WangYunL */
    @PostMapping(value = "/markdown", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<LocalDocumentStore.Document> createFromMarkdown(@RequestBody JsonNode request) throws IOException {
        return ResponseEntity.status(HttpStatus.CREATED).body(intake.markdown(MarkdownWordRequest.read(request)));
    }

    @GetMapping("/{id}/download")
    public ResponseEntity<FileSystemResource> download(@PathVariable("id") String id) throws IOException {
        LocalDocumentStore.Document document = store.require(id);
        SessionIdentity.requireRead(reportAccess, id, document.isInternal());
        return DownloadResponses.attachment(document.getName(), document.format().mediaType(), document.content());
    }
}
