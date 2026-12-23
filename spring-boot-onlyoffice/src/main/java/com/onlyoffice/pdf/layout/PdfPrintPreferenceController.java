package com.onlyoffice.pdf.layout;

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
import javax.servlet.http.HttpServletResponse;

/** 查看 PDF 的打印默认值，下载在同一来源版本上调整的副本。@author WangYunL */
@RestController
@RequestMapping("/api/pdf-print-preferences")
final class PdfPrintPreferenceController {
    private final PdfPrintPreferenceCopies service;

    PdfPrintPreferenceController(PdfPrintPreferenceCopies service) {
        this.service = service;
    }

    @GetMapping("/{id:[0-9a-f-]{36}}")
    ResponseEntity<PdfPrintPreferenceCopies.Summary> inspect(@PathVariable("id") String id,
            @RequestParam("sourceUpdatedAt") String version) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(service.inspect(id, PdfCopyService.sourceVersion(version)));
    }

    @PostMapping("/{id:[0-9a-f-]{36}}")
    void download(@PathVariable("id") String id, @RequestBody JsonNode request, HttpServletResponse response) throws IOException {
        try (PdfCopyService.Download output = service.create(id, PdfPrintPreferencePlan.read(request))) {
            DownloadResponses.sendAttachment(response, output.name, MediaType.APPLICATION_PDF_VALUE, output.file);
        }
    }
}
