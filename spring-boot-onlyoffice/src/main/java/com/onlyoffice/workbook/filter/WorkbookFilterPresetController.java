package com.onlyoffice.workbook.filter;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** 管理当前工作台账号的 Excel 对照筛选预设。@author WangYunL */
@RestController
@RequestMapping("/api/workbook-filter-presets")
class WorkbookFilterPresetController {
    private final WorkbookFilterPresetService service;

    WorkbookFilterPresetController(WorkbookFilterPresetService service) {
        this.service = service;
    }

    @GetMapping
    ResponseEntity<List<WorkbookFilterPresetService.Preset>> list() throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.list());
    }

    @PostMapping
    ResponseEntity<WorkbookFilterPresetService.Preset> create(@RequestBody JsonNode request) throws IOException {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(service.save(request, false));
    }

    @PostMapping("/update")
    ResponseEntity<WorkbookFilterPresetService.Preset> update(@RequestBody JsonNode request) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.save(request, true));
    }

    @PostMapping("/remove")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(@RequestBody JsonNode request) {
        service.remove(request);
    }

    @ExceptionHandler(BadSqlGrammarException.class)
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    Map<String, String> unavailable() {
        return Collections.singletonMap("message", "个人筛选预设暂不可用，请检查工作台数据库的建表脚本");
    }
}
