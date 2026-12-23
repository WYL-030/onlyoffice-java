package com.onlyoffice.document.share;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.storage.LocalDocumentStore;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/** 创建、列出和撤销需要工作台身份，创建响应禁止缓存。@author WangYunL */
@RestController
@RequestMapping("/api/document-shares")
class DocumentShareController {
    private final DocumentShareService shares;

    DocumentShareController(DocumentShareService shares) {
        this.shares = shares;
    }

    @GetMapping
    public List<DocumentShareService.ShareView> list() throws IOException {
        return shares.list();
    }

    @GetMapping("/sources")
    public List<LocalDocumentStore.Document> sources() throws IOException {
        return shares.sources();
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> create(@RequestBody JsonNode request) throws IOException {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(shares.create(request));
    }

    @PostMapping("/{id}/revoke")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(@PathVariable("id") String id) {
        shares.revoke(id);
    }

    /** 对当前账号的已确认分享执行一次批量撤销。@author WangYunL */
    @PostMapping("/revoke-batch")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void revokeBatch(@RequestBody JsonNode request) {
        shares.revokeBatch(request);
    }
}
