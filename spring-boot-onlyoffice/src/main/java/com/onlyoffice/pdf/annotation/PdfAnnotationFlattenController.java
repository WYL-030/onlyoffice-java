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

/** PDF 批注外观检查与按页固定副本下载。@author WangYunL */
@RestController
@RequestMapping("/api/pdf-annotation-flatten")
final class PdfAnnotationFlattenController {
    private final PdfAnnotationFlattenCopies service;

    PdfAnnotationFlattenController(PdfAnnotationFlattenCopies service) {
        this.service = service;
    }

    @GetMapping("/{id:[0-9a-f-]{36}}")
    ResponseEntity<List<PdfAnnotationFlattenCopies.PageMarks>> inspect(@PathVariable("id") String id,
            @RequestParam("sourceUpdatedAt") String version) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(service.inspect(id, PdfCopyService.sourceVersion(version)));
    }

    @PostMapping("/{id:[0-9a-f-]{36}}")
    void download(@PathVariable("id") String id, @RequestBody JsonNode request, HttpServletResponse response) throws IOException {
        try (PdfCopyService.Download output = service.create(id, PdfAnnotationFlattenPlan.read(request))) {
            DownloadResponses.sendAttachment(response, output.name, MediaType.APPLICATION_PDF_VALUE, output.file);
        }
    }
}
