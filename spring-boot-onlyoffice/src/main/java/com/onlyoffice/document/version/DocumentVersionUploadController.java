package com.onlyoffice.document.version;

import com.onlyoffice.document.storage.LocalDocumentStore;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Map;

/** 文件库本地版本上传提供独立的预检和发布接口。@author WangYunL */
@RestController
@RequestMapping("/api/documents/{id}/versions/upload")
class DocumentVersionUploadController {
    private final DocumentVersionUploadService uploads;

    DocumentVersionUploadController(DocumentVersionUploadService uploads) {
        this.uploads = uploads;
    }

    @GetMapping
    Map<String, Object> base(@PathVariable("id") String id) throws IOException {
        return uploads.base(id);
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    LocalDocumentStore.Document upload(@PathVariable("id") String id,
                                       @RequestParam("expectedDigest") String expectedDigest,
                                       @RequestParam("operationId") String operationId,
                                       @RequestParam("name") String name,
                                       @RequestParam(value = "note", defaultValue = "") String note,
                                       @RequestParam("file") MultipartFile file) throws IOException {
        return uploads.upload(id, expectedDigest, operationId, name, note, file);
    }
}
