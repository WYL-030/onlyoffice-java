package com.onlyoffice.document.template;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.storage.LocalDocumentStore;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.List;

/** 模板管理接口沿用工作台身份与 CSRF 校验。@author WangYunL */
@RestController
@RequestMapping("/api/document-templates")
class DocumentTemplateController {
    private final DocumentTemplateLibrary library;

    DocumentTemplateController(DocumentTemplateLibrary library) {
        this.library = library;
    }

    @GetMapping
    public List<DocumentTemplateStore.Entry> list() {
        return library.list();
    }

    @GetMapping("/sources")
    public List<LocalDocumentStore.Document> sources() throws IOException {
        return library.sources();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public DocumentTemplateStore.Entry capture(@RequestBody JsonNode body) throws IOException {
        return library.capture(body.path("fileId").textValue(), body.path("name").asText(""));
    }

    @PostMapping("/{id}/documents")
    @ResponseStatus(HttpStatus.CREATED)
    public LocalDocumentStore.Document create(@PathVariable("id") String id, @RequestBody JsonNode body) throws IOException {
        return library.create(id, body.path("name").asText(""));
    }

    @PostMapping("/{id}/remove")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(@PathVariable("id") String id) {
        library.remove(id);
    }
}
