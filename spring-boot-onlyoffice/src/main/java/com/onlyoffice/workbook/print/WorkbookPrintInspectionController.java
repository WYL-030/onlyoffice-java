package com.onlyoffice.workbook.print;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.conversion.ConversionService;
import com.onlyoffice.document.folder.LibraryFolderIntakeService;
import com.onlyoffice.document.folder.LibraryFolderRequests;
import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.web.DownloadResponses;
import com.onlyoffice.workbook.inspection.WorkbookFormulaInspectionService;

import org.apache.poi.ss.util.CellRangeAddress;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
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
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import javax.servlet.http.HttpServletResponse;

/** 单份工作簿的打印设置和可见工作表的打印 PDF 预览。@author WangYunL */
@RestController
@RequestMapping("/api/documents/{id:[0-9a-f-]{36}}/workbook-print")
class WorkbookPrintInspectionController {
    private final WorkbookFormulaInspectionService inspection;
    private final WorkbookPrintPreview preview;
    private final LibraryFolderIntakeService library;

    WorkbookPrintInspectionController(WorkbookFormulaInspectionService inspection, WorkbookPrintPreview preview,
                                      LibraryFolderIntakeService library) {
        this.inspection = inspection;
        this.preview = preview;
        this.library = library;
    }

    @GetMapping
    ResponseEntity<WorkbookPrintInspection> inspect(@PathVariable("id") String id,
        @RequestParam(value = "revisionId", defaultValue = "") String archive) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(inspection.printSettings(id, archive));
    }

    @PostMapping("/preview")
    void preview(@PathVariable("id") String id, @RequestParam(value = "revisionId", defaultValue = "") String archive,
                 @RequestBody JsonNode request, HttpServletResponse response) throws IOException {
        CellRangeAddress area = WorkbookTemporaryPrintArea.read(request.path("range"));
        WorkbookTemporaryPrintLayout layout = WorkbookTemporaryPrintLayout.read(request);
        try (ConversionService.Result result = preview.previewSheet(id, archive, request.path("revision").asText(),
            request.path("sheet").asText(), area, layout)) {
            response.setContentType(MediaType.APPLICATION_PDF_VALUE);
            response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
            response.setHeader("X-Content-Type-Options", "nosniff");
            response.setContentLengthLong(result.size());
            result.copyTo(response.getOutputStream());
        }
    }

    /** 按前端确认的顺序生成包含各表打印页的单个 PDF。@author WangYunL */
    @PostMapping("/batch-preview")
    void batchPreview(@PathVariable("id") String id, @RequestParam(value = "revisionId", defaultValue = "") String archive,
                      @RequestBody JsonNode request, HttpServletResponse response) throws IOException {
        List<WorkbookPrintBatchSources.Selection> sheets = WorkbookPrintBatchSources.readSelection(request);
        Path target = Files.createTempFile("workbook-print-batch-", ".pdf");
        try {
            preview.previewBatch(id, archive, request.path("revision").asText(), sheets, target);
            response.setContentType(MediaType.APPLICATION_PDF_VALUE);
            response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
            response.setHeader("X-Content-Type-Options", "nosniff");
            response.setContentLengthLong(Files.size(target));
            Files.copy(target, response.getOutputStream());
        } finally {
            Files.deleteIfExists(target);
        }
    }

    /** 打印配置另存成独立工作簿附件，服务端不覆盖源文件。@author WangYunL */
    @PostMapping("/layout-copy")
    void layoutCopy(@PathVariable("id") String id, @RequestBody JsonNode request, HttpServletResponse response) throws IOException {
        List<WorkbookPrintBatchSources.Selection> sheets = WorkbookPrintLayoutCopy.readSelection(request);
        Path target = Files.createTempFile("workbook-print-layout-copy-", ".xlsx");
        try {
            String name = inspection.printLayoutCopy(id, request.path("revision").asText(), sheets, target);
            DownloadResponses.sendAttachment(response, name, DocumentFormat.XLSX.mediaType(), target);
        } finally {
            Files.deleteIfExists(target);
        }
    }

    /** 明确保存时才发布独立文件，源文件与历史版本始终保留。@author WangYunL */
    @PostMapping("/layout-copy/save")
    ResponseEntity<LocalDocumentStore.Document> saveLayoutCopy(@PathVariable("id") String id, @RequestBody JsonNode request)
        throws IOException {
        LibraryFolderIntakeService.requireAuthority();
        String operation = LibraryFolderRequests.uuid(request.path("operationId").asText());
        List<WorkbookPrintBatchSources.Selection> sheets = WorkbookPrintLayoutCopy.readSelection(request);
        Path target = Files.createTempFile("workbook-print-layout-save-", ".xlsx");
        try {
            String name = inspection.printLayoutCopy(id, request.path("revision").asText(), sheets, target);
            return ResponseEntity.status(HttpStatus.CREATED).body(library.publishPrintLayoutCopy(id, operation, name, target));
        } finally {
            Files.deleteIfExists(target);
        }
    }
}
