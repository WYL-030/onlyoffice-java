package com.onlyoffice.document.tag;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.http.HttpStatus;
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
import java.util.Map;

/** 标签维护和多文件关联使用工作台身份及写请求 CSRF。@author WangYunL */
@RestController
@RequestMapping("/api/document-tags")
class DocumentTagController {
    private final DocumentTagService service;

    DocumentTagController(DocumentTagService service) {
        this.service = service;
    }

    @GetMapping
    Map<String, Object> list() throws IOException {
        return service.list();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    DocumentTagStore.Tag create(@RequestBody JsonNode request) {
        return service.create(request);
    }

    @PostMapping("/{id}/rename")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void rename(@PathVariable("id") String id, @RequestBody JsonNode request) {
        service.rename(id, request);
    }

    @PostMapping("/{id}/remove")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(@PathVariable("id") String id) {
        service.remove(id);
    }

    @PostMapping("/{id}/files")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void files(@PathVariable("id") String id, @RequestBody JsonNode request) throws IOException {
        service.changeLinks(id, request);
    }

    /** 外部库可以单独加载标签脚本，原有文件库入口可继续使用。@author WangYunL */
    @ExceptionHandler(BadSqlGrammarException.class)
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    Map<String, String> unavailable() {
        return Collections.singletonMap("message", "个人标签数据表无法访问，请检查对应数据库的标签脚本");
    }
}
