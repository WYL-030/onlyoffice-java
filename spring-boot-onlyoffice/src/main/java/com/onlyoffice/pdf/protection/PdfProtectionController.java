package com.onlyoffice.pdf.protection;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.pdf.copy.PdfCopyService;
import com.onlyoffice.web.DownloadResponses;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.Collections;
import java.util.Map;
import javax.servlet.http.HttpServletResponse;

/** 登录后的 PDF 加密附件下载入口，只有完整附件生成后才发送。@author WangYunL */
@RestController
@RequestMapping("/api/pdf-protection")
final class PdfProtectionController {
    private final PdfProtectionService service;

    PdfProtectionController(PdfProtectionService service) {
        this.service = service;
    }

    @GetMapping
    Map<String, Integer> options() {
        return Collections.singletonMap("keyBits", service.keyBits());
    }

    @PostMapping("/{id}")
    void download(@PathVariable("id") String id, @RequestBody JsonNode request, HttpServletResponse response) throws IOException {
        int bits = service.keyBits();
        try (PdfCopyService.Download result = service.protect(id, PdfProtectionRequest.read(request, bits), bits)) {
            DownloadResponses.sendAttachment(response, result.name, MediaType.APPLICATION_PDF_VALUE, result.file);
        }
    }
}
