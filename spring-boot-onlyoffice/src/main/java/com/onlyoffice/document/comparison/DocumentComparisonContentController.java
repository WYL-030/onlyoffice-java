package com.onlyoffice.document.comparison;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;

/** 选稿时按需核对两份文件，结果不进入缓存和比较记录。@author WangYunL */
@RestController
class DocumentComparisonContentController {
    private final DocumentComparisonContentCheck check;

    DocumentComparisonContentController(DocumentComparisonContentCheck check) {
        this.check = check;
    }

    @PostMapping("/api/documents/compare-content")
    ResponseEntity<DocumentComparisonContentCheck.Result> inspect(@RequestBody JsonNode request) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(check.inspect(request));
    }
}
