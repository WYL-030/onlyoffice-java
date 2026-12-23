package com.onlyoffice.pdf.annotation;

import com.fasterxml.jackson.databind.JsonNode;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.List;
import javax.servlet.http.HttpServletResponse;

/** 核对与源文件版本关联的外链清单，并下载所选页已处理的 PDF。@author WangYunL */
@RestController
@RequestMapping("/api/pdf-link-copy")
final class PdfLinkCopyController {
    private final PdfExternalLinkCopy service;

    PdfLinkCopyController(PdfExternalLinkCopy service) {
        this.service = service;
    }

    @GetMapping("/{id:[0-9a-f-]{36}}")
    ResponseEntity<List<PdfExternalLinkCopy.PageLinks>> inspect(@PathVariable("id") String id,
            @RequestParam("sourceUpdatedAt") String sourceUpdatedAt) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(service.inspect(id, PdfCopyService.sourceVersion(sourceUpdatedAt)));
    }

    @PostMapping("/{id:[0-9a-f-]{36}}")
    void download(@PathVariable("id") String id, @RequestBody JsonNode request, HttpServletResponse response) throws IOException {
        try (PdfCopyService.Download result = service.download(id, PdfLinkCopyPlan.read(request))) {
            DownloadResponses.sendAttachment(response, result.name, MediaType.APPLICATION_PDF_VALUE, result.file);
        }
    }
}
