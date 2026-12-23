package com.onlyoffice.workbook.print;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** 工作簿打印预设的个人查询、保存和删除。@author WangYunL */
@RestController
@RequestMapping("/api/documents/{id:[0-9a-f-]{36}}/workbook-print/presets")
class WorkbookPrintPresetController {
    private final WorkbookPrintPresetService presets;

    WorkbookPrintPresetController(WorkbookPrintPresetService presets) {
        this.presets = presets;
    }

    @GetMapping
    ResponseEntity<List<WorkbookPrintPresetService.Preset>> list(@PathVariable("id") String id) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(presets.list(id));
    }

    @PostMapping
    ResponseEntity<WorkbookPrintPresetService.Preset> save(@PathVariable("id") String id, @RequestBody JsonNode request) throws IOException {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(presets.save(id, request));
    }

    @PostMapping("/update")
    ResponseEntity<WorkbookPrintPresetService.Preset> update(@PathVariable("id") String id, @RequestBody JsonNode request) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(presets.update(id, request));
    }

    @PostMapping("/remove")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(@PathVariable("id") String id, @RequestBody JsonNode request) throws IOException {
        presets.remove(id, request);
    }

    @ExceptionHandler(BadSqlGrammarException.class)
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    Map<String, String> unavailable() {
        return Collections.singletonMap("message", "打印预设暂不可用，请确认对应数据库的打印预设建表脚本");
    }
}
