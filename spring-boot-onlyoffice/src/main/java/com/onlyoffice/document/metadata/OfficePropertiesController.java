package com.onlyoffice.document.metadata;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import javax.servlet.http.HttpServletResponse;

/** 提供 Office 文件标准属性检查和独立清理副本。@author WangYunL */
@RestController
@RequestMapping("/api/documents/{id:[0-9a-f-]{36}}/office-properties")
class OfficePropertiesController {
    private final OfficePropertiesService properties;

    OfficePropertiesController(OfficePropertiesService properties) {
        this.properties = properties;
    }

    @GetMapping
    ResponseEntity<OfficePropertiesPackage.Summary> inspect(@PathVariable("id") String id) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(properties.inspect(id));
    }

    @PostMapping
    void clean(@PathVariable("id") String id, @RequestBody JsonNode options, HttpServletResponse response) throws IOException {
        properties.download(id, options, response);
    }
}
