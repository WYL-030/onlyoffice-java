package com.onlyoffice.pdf.navigation;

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
import java.time.Instant;
import javax.servlet.http.HttpServletResponse;

/** 从经过权限和版本检查的 PDF 生成分页标签副本。@author WangYunL */
@RestController
@RequestMapping("/api/pdf-page-labels")
class PdfPageLabelController {
    private final PdfCopyService copies;

    PdfPageLabelController(PdfCopyService copies) {
        this.copies = copies;
    }

    @PostMapping("/{id}")
    void download(@PathVariable("id") String id, @RequestBody JsonNode request, HttpServletResponse response) throws IOException {
        PdfPageLabelPlan plan = PdfPageLabelPlan.read(request.path("sections"));
        Instant version = PdfCopyService.sourceVersion(request.path("sourceUpdatedAt").asText());
        try (PdfCopyService.Download result = copies.create(id, version, "-页码标签", (pdf, output) -> {
            pdf.getDocumentCatalog().setPageLabels(plan.labels(pdf));
            pdf.save(output.toFile());
        })) {
            DownloadResponses.sendAttachment(response, result.name, MediaType.APPLICATION_PDF_VALUE, result.file);
        }
    }
}
