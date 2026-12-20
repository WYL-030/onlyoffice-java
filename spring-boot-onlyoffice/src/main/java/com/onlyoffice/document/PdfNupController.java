package com.onlyoffice.document;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.web.DownloadResponses;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletResponse;
import java.io.IOException;

/** 下载 PDF 多页合版成品。@author WangYunL */
@RestController
@RequestMapping("/api/pdf-nup")
final class PdfNupController {
    private final PdfNupService service;

    PdfNupController(PdfNupService service) {
        this.service = service;
    }

    @PostMapping("/{id}")
    void download(@PathVariable("id") String id, @RequestBody JsonNode body, HttpServletResponse response) throws IOException {
        try (PdfCopyService.Download result = service.impose(id, PdfNupRequest.read(body))) {
            DownloadResponses.sendAttachment(response, result.name, MediaType.APPLICATION_PDF_VALUE, result.file);
        }
    }
}
