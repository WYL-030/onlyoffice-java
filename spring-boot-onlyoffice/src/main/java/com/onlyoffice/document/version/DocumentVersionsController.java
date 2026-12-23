package com.onlyoffice.document.version;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.web.DownloadResponses;

import org.springframework.core.io.FileSystemResource;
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

/** 按文档谱系查询保存记录，提供精确历史内容的下载与复制。@author WangYunL */
@RestController
@RequestMapping("/api/documents/{id}/versions")
class DocumentVersionsController {
    private final DocumentRevisionLibrary revisions;
    private final DocumentCheckpointService checkpoints;

    DocumentVersionsController(DocumentRevisionLibrary revisions, DocumentCheckpointService checkpoints) {
        this.revisions = revisions;
        this.checkpoints = checkpoints;
    }

    /** 当前文件和从它保存的新版本共享同一保存记录。@author WangYunL */
    @GetMapping
    public List<ObjectNode> history(@PathVariable("id") String id) throws IOException {
        return revisions.history(id);
    }

    /** 新建标记前先取得当前已保存内容的核验凭据。@author WangYunL */
    @GetMapping("/checkpoint")
    public ResponseEntity<DocumentCheckpointService.Base> checkpointBase(@PathVariable("id") String id) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(checkpoints.base(id));
    }

    /** 确认当前版本仍匹配后写入共享标记。@author WangYunL */
    @PostMapping("/checkpoint")
    public DocumentCheckpointMetadata.Entry checkpoint(@PathVariable("id") String id, @RequestBody JsonNode request) throws IOException {
        return checkpoints.save(id, null, request);
    }

    /** 历史快照已有独立摘要，修改标记时复核快照及标记轮次。@author WangYunL */
    @PostMapping("/{digest}/checkpoint")
    public DocumentCheckpointMetadata.Entry updateCheckpoint(@PathVariable("id") String id, @PathVariable("digest") String digest,
                                                              @RequestBody JsonNode request) throws IOException {
        return checkpoints.save(id, digest, request);
    }

    @GetMapping("/{digest}/download")
    public ResponseEntity<FileSystemResource> download(@PathVariable("id") String id,
                                                       @PathVariable("digest") String digest) throws IOException {
        LocalDocumentStore.Document document = revisions.source(id, digest);
        return DownloadResponses.attachment(document.getName(), document.format().mediaType(), document.content());
    }

    @PostMapping("/{digest}/copy")
    @ResponseStatus(HttpStatus.CREATED)
    public LocalDocumentStore.Document copy(@PathVariable("id") String id, @PathVariable("digest") String digest,
                                             @RequestBody JsonNode request) throws IOException {
        return revisions.copy(id, digest, request.path("name").asText(""));
    }
}
