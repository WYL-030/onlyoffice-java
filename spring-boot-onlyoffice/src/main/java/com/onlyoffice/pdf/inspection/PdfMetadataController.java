package com.onlyoffice.pdf.inspection;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.pdf.copy.PdfCopyService;
import com.onlyoffice.web.DownloadResponses;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import javax.servlet.http.HttpServletResponse;

/** 文档级元数据清理的附件入口。@author WangYunL */
@RestController
@RequestMapping("/api/pdf-metadata")
final class PdfMetadataController {
    private final PdfMetadataService service;

    PdfMetadataController(PdfMetadataService service) {
        this.service = service;
    }

    @PostMapping("/{id}/clean")
    void clean(@PathVariable("id") String id, @RequestBody JsonNode request, HttpServletResponse response) throws IOException {
        try (PdfCopyService.Download result = service.clean(id, PdfCopyService.sourceVersion(request.path("sourceUpdatedAt").asText()))) {
            DownloadResponses.sendAttachment(response, result.name, MediaType.APPLICATION_PDF_VALUE, result.file);
        }
    }

    /** 交付具有指定发布属性的独立 PDF 附件。@author WangYunL */
    @PostMapping("/{id}/publication")
    void publication(@PathVariable("id") String id, @RequestBody JsonNode request, HttpServletResponse response) throws IOException {
        PdfPublicationProperties properties = PdfPublicationProperties.read(request.path("properties"));
        try (PdfCopyService.Download result = service.publication(id,
                PdfCopyService.sourceVersion(request.path("sourceUpdatedAt").asText()), properties)) {
            DownloadResponses.sendAttachment(response, result.name, MediaType.APPLICATION_PDF_VALUE, result.file);
        }
    }
}
