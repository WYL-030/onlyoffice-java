package com.onlyoffice.workbook.copy;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.web.DownloadResponses;
import com.onlyoffice.workbook.inspection.WorkbookFormulaInspectionService;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.servlet.http.HttpServletResponse;

/** 提供 Excel 数值副本的缓存预检和附件下载。@author WangYunL */
@RestController
@RequestMapping("/api/documents/{id:[0-9a-f-]{36}}/workbook-values")
class WorkbookValuesCopyController {
    private final WorkbookFormulaInspectionService inspection;

    WorkbookValuesCopyController(WorkbookFormulaInspectionService inspection) {
        this.inspection = inspection;
    }

    @GetMapping
    ResponseEntity<WorkbookValuesCopy.Report> report(@PathVariable("id") String id) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(inspection.valuesCopyReport(id));
    }

    @PostMapping("/download")
    void download(@PathVariable("id") String id, @RequestBody JsonNode body, HttpServletResponse response) throws IOException {
        Path output = Files.createTempFile("workbook-values-", ".xlsx");
        try {
            String name = inspection.valuesCopy(id, body.path("revision").asText(""), output);
            DownloadResponses.sendAttachment(response, name, DocumentFormat.XLSX.mediaType(), output);
        } finally {
            Files.deleteIfExists(output);
        }
    }
}
