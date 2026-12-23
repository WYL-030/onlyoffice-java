package com.onlyoffice.pdf.annotation;

import com.onlyoffice.document.storage.LocalDocumentStore;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;

/** PDF 批注副本发布入口，原文件读取权限在保存时复核。@author WangYunL */
@RestController
@RequestMapping("/api/documents/{id}/annotated-copy")
class PdfAnnotationCopyController {
    private final PdfAnnotationCopies copies;

    PdfAnnotationCopyController(PdfAnnotationCopies copies) {
        this.copies = copies;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    LocalDocumentStore.Document save(@PathVariable("id") String id, @RequestParam("operationId") String operationId,
                                     @RequestParam("name") String name, @RequestParam("file") MultipartFile file) throws IOException {
        return copies.save(id, operationId, name, file);
    }
}
