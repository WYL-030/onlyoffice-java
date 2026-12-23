package com.onlyoffice.workbook.inspection;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.Map;

/** 提供单份 XLSX 公式检查及当前版本的只读定位配置。@author WangYunL */
@RestController
@RequestMapping("/api/documents/{id:[0-9a-f-]{36}}/formula-inspection")
class WorkbookFormulaInspectionController {
    private final WorkbookFormulaInspectionService inspection;

    WorkbookFormulaInspectionController(WorkbookFormulaInspectionService inspection) {
        this.inspection = inspection;
    }

    @GetMapping
    ResponseEntity<WorkbookFormulaReport> inspect(@PathVariable("id") String id) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(inspection.inspect(id));
    }

    /** 返回单份工作簿的定义名称及可定位范围。@author WangYunL */
    @GetMapping("/names")
    ResponseEntity<WorkbookDefinedNameInventory.Report> names(@PathVariable("id") String id) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(inspection.names(id));
    }

    /** 查找覆盖指定单元格的静态名称和表格。@author WangYunL */
    @GetMapping("/names/cell")
    ResponseEntity<WorkbookDefinedNameInventory.Report> namesAtCell(@PathVariable("id") String id,
            @RequestParam("revision") String revision, @RequestParam("sheet") String sheet,
            @RequestParam("address") String address) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(inspection.namesAtCell(id, revision, sheet, address));
    }

    /** 从同一保存版本查找指定名称的直接公式引用。@author WangYunL */
    @GetMapping("/names/usages")
    ResponseEntity<WorkbookNameUsages.Result> nameUsages(@PathVariable("id") String id, @RequestParam("revision") String revision,
                                                        @RequestParam("number") int number) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(inspection.nameUsages(id, revision, number));
    }

    @PostMapping("/preview")
    ResponseEntity<Map<String, Object>> preview(@PathVariable("id") String id, @RequestBody JsonNode request) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(inspection.preview(id, request.path("revision").asText()));
    }
}
