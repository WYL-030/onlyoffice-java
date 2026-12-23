package com.onlyoffice.document.storage;

import com.fasterxml.jackson.databind.JsonNode;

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

/** 普通文件回收站的移动、恢复与查询入口。@author WangYunL */
@RestController
@RequestMapping("/api/documents/trash")
class DocumentTrashController {
    private final DocumentTrashService trash;
    private final DocumentTrashBatch batch;

    DocumentTrashController(DocumentTrashService trash, DocumentTrashBatch batch) {
        this.trash = trash;
        this.batch = batch;
    }

    @GetMapping
    List<DocumentTrashService.Entry> list() throws IOException {
        return trash.list();
    }

    /** 有效批次按文件返回结果，编辑冲突和过期状态只影响对应的文件。@author WangYunL */
    @PostMapping("/batch/move")
    List<DocumentTrashBatch.Result> batchMove(@RequestBody JsonNode request) {
        return batch.apply(request, false);
    }

    @PostMapping("/batch/restore")
    List<DocumentTrashBatch.Result> batchRestore(@RequestBody JsonNode request) {
        return batch.apply(request, true);
    }

    @PostMapping("/{id}/move")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void move(@PathVariable("id") String id, @RequestBody JsonNode request) throws IOException {
        trash.move(id, request);
    }

    @PostMapping("/{id}/restore")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void restore(@PathVariable("id") String id, @RequestBody JsonNode request) throws IOException {
        trash.restore(id, request);
    }
}
