package com.onlyoffice.workbook.inspection;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onlyoffice.document.csv.CsvExcelImportSource;
import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.web.DownloadResponses;
import com.onlyoffice.workbook.copy.WorkbookClearInputRange;
import com.onlyoffice.workbook.copy.WorkbookTrimSpaces;
import com.onlyoffice.workbook.inspection.validation.WorkbookConditionalFormatInventory;
import com.onlyoffice.workbook.inspection.validation.WorkbookConditionalOverlap;
import com.onlyoffice.workbook.inspection.validation.WorkbookValidationCoverage;
import com.onlyoffice.workbook.inspection.validation.WorkbookValidationInventory;
import com.onlyoffice.workbook.inspection.validation.WorkbookValidationValueCheck;

import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import javax.servlet.http.HttpServletResponse;

/** 提供已授权 XLSX 的只读结构概览。@author WangYunL */
@RestController
@RequestMapping("/api/documents/{id:[0-9a-f-]{36}}/workbook-structure")
class WorkbookStructureInspectionController {
    private static final String REVISION_HEADER = "X-Office-Workbook-Revision";
    private final WorkbookFormulaInspectionService inspection;
    private final ObjectMapper json;

    WorkbookStructureInspectionController(WorkbookFormulaInspectionService inspection, ObjectMapper json) {
        this.inspection = inspection;
        this.json = json;
    }

    @GetMapping
    ResponseEntity<List<WorkbookStructureInspection.Sheet>> inspect(@PathVariable("id") String id) throws IOException {
        WorkbookFormulaInspectionService.Structure result = inspection.structure(id);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header(REVISION_HEADER, result.revision).body(result.sheets);
    }

    /** 使用结构检查的源版本生成可见性副本。@author WangYunL */
    @PostMapping("/visibility-copy")
    void visibilityCopy(@PathVariable("id") String id, @RequestBody JsonNode body, HttpServletResponse response) throws IOException {
        Path output = Files.createTempFile("workbook-visibility-", ".xlsx");
        try {
            String name = inspection.visibilityCopy(id, body.path("revision").asText(""), body.path("changes"), output);
            DownloadResponses.sendAttachment(response, name, DocumentFormat.XLSX.mediaType(), output);
        } finally {
            Files.deleteIfExists(output);
        }
    }

    /** 下载批量设置窗格的工作簿副本。@author WangYunL */
    @PostMapping("/freeze-copy")
    void freezeCopy(@PathVariable("id") String id, @RequestBody JsonNode body, HttpServletResponse response) throws IOException {
        Path output = Files.createTempFile("workbook-freeze-", ".xlsx");
        try {
            String name = inspection.freezeCopy(id, body, output);
            DownloadResponses.sendAttachment(response, name, DocumentFormat.XLSX.mediaType(), output);
        } finally {
            Files.deleteIfExists(output);
        }
    }

    /** 从结构快照另存所选工作表的标签颜色。@author WangYunL */
    @PostMapping("/tab-color-copy")
    void tabColorCopy(@PathVariable("id") String id, @RequestBody JsonNode body, HttpServletResponse response) throws IOException {
        Path output = Files.createTempFile("workbook-tab-colors-", ".xlsx");
        try {
            String name = inspection.tabColorCopy(id, body, output);
            DownloadResponses.sendAttachment(response, name, DocumentFormat.XLSX.mediaType(), output);
        } finally {
            Files.deleteIfExists(output);
        }
    }

    /** 预览录入区待清除的常量位置和数量。@author WangYunL */
    @PostMapping("/clear-input-preview")
    ResponseEntity<WorkbookClearInputRange.Report> clearInputPreview(@PathVariable("id") String id, @RequestBody JsonNode body)
        throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(inspection.clearInputPreview(id, body));
    }

    /** 使用预览对应的工作簿版本下载独立附件。@author WangYunL */
    @PostMapping("/clear-input-copy")
    void clearInputCopy(@PathVariable("id") String id, @RequestBody JsonNode body, HttpServletResponse response) throws IOException {
        Path output = Files.createTempFile("workbook-clear-input-", ".xlsx");
        try {
            String name = inspection.clearInputCopy(id, body, output);
            DownloadResponses.sendAttachment(response, name, DocumentFormat.XLSX.mediaType(), output);
        } finally {
            Files.deleteIfExists(output);
        }
    }

    /**
     * 返回选定区域内可清理的文本明细，禁止缓存工作表内容。
     *
     * @param id 文件标识
     * @param body 范围、处理规则与检查版本
     * @return 本次范围对应的待选变更
     * @throws IOException 工作簿快照读取失败
     * @author WangYunL
     * @since 2026-12-20
     */
    @PostMapping("/trim-spaces-preview")
    ResponseEntity<WorkbookTrimSpaces.Report> trimSpacesPreview(@PathVariable("id") String id, @RequestBody JsonNode body)
        throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(inspection.trimSpacesPreview(id, body));
    }

    /**
     * 下载仅清理已勾选文本的工作簿，发送成功或失败均删除临时附件。
     *
     * @param id 文件标识
     * @param body 和预览一致的规则、检查版本与用户选择
     * @param response 独立工作簿下载响应
     * @throws IOException 附件生成或发送失败
     * @author WangYunL
     * @since 2026-12-20
     */
    @PostMapping("/trim-spaces-copy")
    void trimSpacesCopy(@PathVariable("id") String id, @RequestBody JsonNode body, HttpServletResponse response) throws IOException {
        Path output = Files.createTempFile("workbook-trim-spaces-", ".xlsx");
        try {
            String name = inspection.trimSpacesCopy(id, body, output);
            DownloadResponses.sendAttachment(response, name, DocumentFormat.XLSX.mediaType(), output);
        } finally {
            Files.deleteIfExists(output);
        }
    }

    /** 在指定工作表及单行范围检查表头。@author WangYunL */
    @GetMapping("/header-check")
    ResponseEntity<WorkbookHeaderInspection.Report> headers(@PathVariable("id") String id, @RequestParam("revision") String revision,
            @RequestParam("sheet") String sheet, @RequestParam("range") String range) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(inspection.headers(id, revision, sheet, range));
    }

    /** 按指定列核对已保存数据行。@author WangYunL */
    @GetMapping("/duplicate-rows")
    ResponseEntity<WorkbookDuplicateRows.Report> duplicateRows(@PathVariable("id") String id,
            @RequestParam("revision") String revision, @RequestParam("sheet") String sheet,
            @RequestParam("range") String range, @RequestParam("columns") String columns,
            @RequestParam(value = "header", defaultValue = "true") boolean header) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(inspection.duplicateRows(id, revision, sheet, range, columns, header));
    }

    /** 按选区检查已保存的必填单元格。@author WangYunL */
    @GetMapping("/required-columns")
    ResponseEntity<WorkbookRequiredColumns.Report> requiredColumns(@PathVariable("id") String id,
            @RequestParam("revision") String revision, @RequestParam("sheet") String sheet,
            @RequestParam("range") String range, @RequestParam("columns") String columns,
            @RequestParam(value = "header", defaultValue = "true") boolean header,
            @RequestParam(value = "includeEmpty", defaultValue = "false") boolean includeEmpty) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(inspection.requiredColumns(id, revision, sheet, range, columns, header, includeEmpty));
    }

    /** 统计源工作表中指定列的已保存值。@author WangYunL */
    @GetMapping("/column-profile")
    ResponseEntity<WorkbookColumnProfile.Report> columnProfile(@PathVariable("id") String id,
            @RequestParam("revision") String revision, @RequestParam("sheet") String sheet, @RequestParam("range") String range,
            @RequestParam(value = "header", defaultValue = "true") boolean header,
            @RequestParam(value = "excludeHidden", defaultValue = "false") boolean excludeHidden) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(inspection.columnProfile(id, revision, sheet, range, header, excludeHidden));
    }

    /** 返回源工作簿保存的数据验证规则。@author WangYunL */
    @GetMapping("/validations")
    ResponseEntity<WorkbookValidationInventory.Report> validations(@PathVariable("id") String id) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(inspection.validations(id));
    }

    /** 只列出保存的条件格式规则，不重新求值。@author WangYunL */
    @GetMapping("/conditional-formats")
    ResponseEntity<WorkbookConditionalFormatInventory.Report> conditionalFormats(@PathVariable("id") String id) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(inspection.conditionalFormats(id));
    }

    /** 读取已保存链接，不打开外部地址。@author WangYunL */
    @GetMapping("/hyperlinks")
    ResponseEntity<WorkbookHyperlinkInventory.Report> hyperlinks(@PathVariable("id") String id) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(inspection.hyperlinks(id));
    }

    /** 列出当前保存版本的备注和讨论，不修改原文件。@author WangYunL */
    @GetMapping("/comments")
    ResponseEntity<WorkbookCommentInventory.Report> comments(@PathVariable("id") String id) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(inspection.comments(id));
    }

    /** 批注关键字查找在节选和列表截断前执行。@author WangYunL */
    @GetMapping("/comments/search")
    ResponseEntity<WorkbookCommentInventory.Report> searchComments(@PathVariable("id") String id,
            @RequestParam("revision") String revision, @RequestParam("query") String query) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(inspection.searchComments(id, revision, query));
    }

    /** 按来源表、单元格和序号打开已保存批注内容。@author WangYunL */
    @GetMapping("/comments/detail")
    ResponseEntity<WorkbookCommentInventory.Detail> commentDetail(@PathVariable("id") String id,
            @RequestParam("revision") String revision, @RequestParam("sheet") String sheet,
            @RequestParam("address") String address, @RequestParam("number") int number) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(inspection.commentDetail(id, revision, sheet, address, number));
    }

    /** 同时读取筛选条目的完整内容，客户端沿用文本安全的 CSV 编码。@author WangYunL */
    @PostMapping("/comments/export")
    ResponseEntity<List<String>> commentExport(@PathVariable("id") String id, @RequestBody JsonNode request) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(inspection.commentExport(id, WorkbookCommentExport.parse(request)));
    }

    /** 查找内部目标覆盖指定单格的链接。@author WangYunL */
    @GetMapping("/hyperlinks/target")
    ResponseEntity<WorkbookHyperlinkInventory.Report> hyperlinksTo(@PathVariable("id") String id,
            @RequestParam("revision") String revision, @RequestParam("sheet") String sheet,
            @RequestParam("address") String address) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(inspection.hyperlinksTo(id, revision, sheet, address));
    }

    /** 按实际范围反查单格覆盖的条件格式，保留原优先级。@author WangYunL */
    @GetMapping("/conditional-formats/cell")
    ResponseEntity<WorkbookConditionalFormatInventory.Report> conditionalFormatsAt(@PathVariable("id") String id,
            @RequestParam("revision") String revision, @RequestParam("sheet") String sheet,
            @RequestParam("address") String address) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(inspection.conditionalFormatsAt(id, revision, sheet, address));
    }

    /** 查找规则适用范围的几何交集。@author WangYunL */
    @GetMapping("/conditional-formats/overlaps")
    ResponseEntity<WorkbookConditionalOverlap.Report> conditionalOverlaps(@PathVariable("id") String id,
            @RequestParam("revision") String revision, @RequestParam(value = "sheet", defaultValue = "") String sheet) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(inspection.conditionalOverlaps(id, revision, sheet));
    }

    /** 返回覆盖指定单格的所有已保存规则。@author WangYunL */
    @GetMapping("/validations/cell")
    ResponseEntity<WorkbookValidationInventory.Report> validationAt(@PathVariable("id") String id,
            @RequestParam("revision") String revision, @RequestParam("sheet") String sheet,
            @RequestParam("address") String address) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(inspection.validationAt(id, revision, sheet, address));
    }

    /** 逐格核对确定的验证规则，源文件不写回。@author WangYunL */
    @GetMapping("/validations/values")
    ResponseEntity<WorkbookValidationValueCheck.Report> validationValues(@PathVariable("id") String id,
            @RequestParam("revision") String revision, @RequestParam(value = "sheet", defaultValue = "") String sheet) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(inspection.validationValues(id, revision, sheet));
    }

    /** 返回指定录入区域中没有约束型验证声明的位置。@author WangYunL */
    @GetMapping("/validations/coverage")
    ResponseEntity<WorkbookValidationCoverage.Report> validationCoverage(@PathVariable("id") String id,
            @RequestParam("revision") String revision, @RequestParam("sheet") String sheet,
            @RequestParam("range") String range) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(inspection.validationCoverage(id, revision, sheet, range));
    }

    /** 返回选定分隔符的安全文本 CSV，缺省沿用逗号。@author WangYunL */
    @GetMapping("/csv")
    ResponseEntity<byte[]> csv(@PathVariable("id") String id, @RequestParam("sheet") int sheet, @RequestParam("revision") String revision,
                               @RequestParam(value = "range", defaultValue = "") String range,
                               @RequestParam(value = "includeHidden", defaultValue = "false") boolean includeHidden,
                               @RequestParam(value = "separator", defaultValue = "comma") String separator) throws IOException {
        WorkbookSheetCsv.Export result = inspection.csv(id, sheet, revision, range, includeHidden,
            CsvExcelImportSource.delimiter(separator));
        String disposition = ContentDisposition.attachment().filename(result.filename, StandardCharsets.UTF_8).build().toString();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header(HttpHeaders.CONTENT_DISPOSITION, disposition)
            .contentType(MediaType.parseMediaType("text/csv;charset=UTF-8")).body(result.bytes);
    }

    /** 多页签共享一次读取并以归档交付，各表独立保留导出结果。@author WangYunL */
    @PostMapping("/csv/batch")
    void batch(@PathVariable("id") String id, @RequestBody JsonNode request, HttpServletResponse response) throws IOException {
        WorkbookSheetCsvArchive batch = WorkbookSheetCsvArchive.read(request);
        Path archive = Files.createTempFile("office-sheet-csv-", ".zip");
        try {
            int exported = inspection.csvArchive(id, batch, archive, json);
            response.setHeader("X-Office-Exported-Sheets", Integer.toString(exported));
            response.setHeader("X-Office-Skipped-Sheets", Integer.toString(batch.count() - exported));
            DownloadResponses.sendAttachment(response, "工作表数据.zip", "application/zip", archive);
        } finally {
            Files.deleteIfExists(archive);
        }
    }
}
