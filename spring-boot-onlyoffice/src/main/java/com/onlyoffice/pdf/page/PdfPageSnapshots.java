package com.onlyoffice.pdf.page;

import com.onlyoffice.document.storage.DocumentDigest;
import com.onlyoffice.document.storage.LocalDocumentStore;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 一次页面整理使用同一批不可变快照，集中计算校验摘要和释放快照。@author WangYunL */
final class PdfPageSnapshots implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(PdfPageSnapshots.class);
    private final LocalDocumentStore store;
    private final long limit;
    private final List<Path> paths = new ArrayList<>();
    private final Map<String, Source> sources = new LinkedHashMap<>();

    PdfPageSnapshots(LocalDocumentStore store, long limit) {
        this.store = store;
        this.limit = limit;
    }

    void capture(List<LocalDocumentStore.Document> documents) throws IOException {
        long bytes = 0;
        for (LocalDocumentStore.Document document : documents) {
            Path path = store.snapshot(document, UUID.randomUUID().toString().replace("-", ""));
            paths.add(path);
            bytes += Files.size(path);
            if (bytes > limit) {
                throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "源 PDF 总大小超过文件库大小上限");
            }
            sources.put(document.getId(), new Source(path, document.getName(), DocumentDigest.sha256(path)));
        }
    }

    Source get(String id) {
        return sources.get(id);
    }

    /** 所有调用方使用同样的快照版本冲突提示。@author WangYunL */
    static void requireRevision(String requested, String actual) {
        if (!actual.equals(requested)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "源 PDF 已更新，请重新加入该文件");
        }
    }

    @Override
    public void close() {
        for (Path path : paths) {
            try {
                Files.deleteIfExists(path);
            } catch (IOException failure) {
                LOG.warn("无法清理 PDF 页面整理快照", failure);
            }
        }
    }

    /** 已固定字节内容的一个 PDF 来源。@author WangYunL */
    static final class Source {
        final Path path;
        final String name;
        final String revision;

        Source(Path path, String name, String revision) {
            this.path = path;
            this.name = name;
            this.revision = revision;
        }

        void requireRevision(String requested) {
            PdfPageSnapshots.requireRevision(requested, revision);
        }
    }
}
