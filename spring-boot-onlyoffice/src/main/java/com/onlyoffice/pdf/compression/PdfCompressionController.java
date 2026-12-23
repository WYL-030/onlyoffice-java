package com.onlyoffice.pdf.compression;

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

/** PDF 压缩副本的请求及附件响应。@author WangYunL */
@RestController
@RequestMapping("/api/pdf-compression")
final class PdfCompressionController {
    private final PdfCompressionService service;

    PdfCompressionController(PdfCompressionService service) {
        this.service = service;
    }

    @PostMapping("/{id}/download")
    void download(@PathVariable("id") String id, @RequestBody JsonNode request, HttpServletResponse response) throws IOException {
        PdfCompressionProfile profile = PdfCompressionProfile.read(request.path("profile").asText());
        try (PdfCompressionService.Outcome result = service.compress(id,
            PdfCopyService.sourceVersion(request.path("sourceUpdatedAt").asText()), profile)) {
            response.setHeader("X-Office-Input-Bytes", Long.toString(result.sourceBytes));
            response.setIntHeader("X-Office-Optimized-Images", result.images);
            DownloadResponses.sendAttachment(response, result.download.name, MediaType.APPLICATION_PDF_VALUE, result.download.file);
        }
    }
}
