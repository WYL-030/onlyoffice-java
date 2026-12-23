package com.onlyoffice.pdf.attachment;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.pdf.copy.PdfCopyService;
import com.onlyoffice.web.DownloadResponses;

import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.List;
import javax.servlet.http.HttpServletResponse;

/** 为当前账号提供普通文件附件来源与独立 PDF 副本。@author WangYunL */
@RestController
@RequestMapping("/api/documents/{id:[0-9a-f-]{36}}/pdf-attachment-copy")
class PdfAttachmentCopyController {
    private final PdfAttachmentSources sources;
    private final PdfAttachmentCopyService copies;

    PdfAttachmentCopyController(PdfAttachmentSources sources, PdfAttachmentCopyService copies) {
        this.sources = sources;
        this.copies = copies;
    }

    @GetMapping("/sources")
    ResponseEntity<List<LocalDocumentStore.Document>> list(@PathVariable("id") String id) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(sources.list(id));
    }

    @PostMapping
    void download(@PathVariable("id") String id, @RequestBody JsonNode request, HttpServletResponse response) throws IOException {
        try (PdfCopyService.Download result = copies.create(id, PdfAttachmentRequest.read(request))) {
            DownloadResponses.sendAttachment(response, result.name, MediaType.APPLICATION_PDF_VALUE, result.file);
        }
    }
}
