package com.onlyoffice.integration.documentserver;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 工作台连接诊断接口继承原有身份与 CSRF 规则。@author WangYunL */
@RestController
@RequestMapping("/api/onlyoffice/diagnostics")
class DocumentServerDiagnosticController {
    private final DocumentServerDiagnostics diagnostics;

    DocumentServerDiagnosticController(DocumentServerDiagnostics diagnostics) {
        this.diagnostics = diagnostics;
    }

    @GetMapping
    public Map<String, Object> summary() {
        return diagnostics.summary();
    }

    @PostMapping("/conversion")
    public Map<String, Object> convertProbe() {
        return diagnostics.convertProbe();
    }
}
