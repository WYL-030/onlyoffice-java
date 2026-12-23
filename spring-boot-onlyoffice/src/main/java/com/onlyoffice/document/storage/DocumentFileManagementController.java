package com.onlyoffice.document.storage;

import com.fasterxml.jackson.databind.JsonNode;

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

/** 普通文件重命名与创建同格式副本的 HTTP 入口。@author WangYunL */
@RestController
@RequestMapping("/api/documents/{id}")
class DocumentFileManagementController {
    private final DocumentFileManagement files;
    private final DocumentEditLocks editLocks;
    private final DocumentFileDetails details;

    DocumentFileManagementController(DocumentFileManagement files, DocumentEditLocks editLocks, DocumentFileDetails details) {
        this.files = files;
        this.editLocks = editLocks;
        this.details = details;
    }

    @PostMapping("/rename")
    LocalDocumentStore.Document rename(@PathVariable("id") String id, @RequestBody JsonNode request) throws IOException {
        return files.rename(id, request);
    }

    @PostMapping("/copy")
    @ResponseStatus(HttpStatus.CREATED)
    LocalDocumentStore.Document copy(@PathVariable("id") String id, @RequestBody JsonNode request) throws IOException {
        return files.copy(id, request);
    }

    /** 通过工作台显式设置普通文档的编辑保护状态。@author WangYunL */
    @PostMapping("/edit-lock")
    LocalDocumentStore.Document editLock(@PathVariable("id") String id, @RequestBody JsonNode request) throws IOException {
        return editLocks.set(id, request);
    }

    /** 读取普通文件属性和共享说明。@author WangYunL */
    @GetMapping("/info")
    DocumentFileDetails.Details info(@PathVariable("id") String id) throws IOException {
        return details.read(id);
    }

    /** 按需计算可读文件的内容校验值，响应不使用缓存。@author WangYunL */
    @GetMapping("/checksum")
    ResponseEntity<DocumentFileDetails.Checksum> checksum(@PathVariable("id") String id) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(details.checksum(id));
    }

    @PostMapping("/description")
    DocumentFileDetails.Details description(@PathVariable("id") String id, @RequestBody JsonNode request) throws IOException {
        return details.update(id, request);
    }
}
