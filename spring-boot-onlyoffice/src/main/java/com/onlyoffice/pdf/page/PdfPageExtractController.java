package com.onlyoffice.pdf.page;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.pdf.copy.PdfCopyService;
import com.onlyoffice.web.DownloadResponses;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.time.Instant;
import javax.servlet.http.HttpServletResponse;

/** 提取文件库 PDF 的指定页并下载，响应结束后回收临时文件。@author WangYunL */
@RestController
final class PdfPageExtractController {
    private final PdfPageExtractService service;

    PdfPageExtractController(PdfPageExtractService service) {
        this.service = service;
    }

    @PostMapping("/api/pdf-pages/sources/{id}/extract")
    void download(@PathVariable("id") String id, @RequestBody JsonNode body, HttpServletResponse response) throws IOException {
        JsonNode pages = body.path("pages");
        if (!pages.isTextual()) {
            throw PdfPagePlan.invalid("请填写要提取的 PDF 页码");
        }
        Instant version = PdfCopyService.sourceVersion(body.path("sourceUpdatedAt").asText(""));
        boolean navigation = !body.has("preserveNavigation") || PdfPagePlan.preserveNavigation(body);
        JsonNode pageLabels = body.path("preservePageLabels");
        if (!pageLabels.isMissingNode() && !pageLabels.isBoolean()) {
            throw PdfPagePlan.invalid("页码标签保留选项必须为布尔值");
        }
        try (PdfCopyService.Download result = service.extract(id, version, pages.textValue(), navigation, pageLabels.asBoolean(false),
            body.path("bookmarks"))) {
            DownloadResponses.sendAttachment(response, result.name, MediaType.APPLICATION_PDF_VALUE, result.file);
        }
    }
}
