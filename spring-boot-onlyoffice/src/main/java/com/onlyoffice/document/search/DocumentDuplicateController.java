package com.onlyoffice.document.search;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;

/** 按需检查当前账号可见的普通文件。@author WangYunL */
@RestController
@RequestMapping("/api/documents/duplicates")
class DocumentDuplicateController {
    private final DocumentDuplicateScanner scanner;

    DocumentDuplicateController(DocumentDuplicateScanner scanner) {
        this.scanner = scanner;
    }

    @PostMapping
    ResponseEntity<DocumentDuplicateScanner.Result> scan(@RequestBody(required = false) JsonNode input) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(scanner.scan(DocumentDuplicateScope.read(input)));
    }
}
