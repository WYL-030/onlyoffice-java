package com.onlyoffice.document.storage;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.report.ReportDocumentAccess;
import com.onlyoffice.security.SessionIdentity;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.channels.Channels;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.StandardOpenOption;
import java.util.UUID;

/** 管理普通库文件的名称及已保存副本，受报告文件可写边界约束。@author WangYunL */
@Service
public class DocumentFileManagement {
    private final LocalDocumentStore store;
    private final ReportDocumentAccess reports;

    DocumentFileManagement(LocalDocumentStore store, ReportDocumentAccess reports) {
        this.store = store;
        this.reports = reports;
    }

    /** 用调用方看到的名称保护并发改名，同名重试可直接返回。@author WangYunL */
    LocalDocumentStore.Document rename(String id, JsonNode request) throws IOException {
        String expected = request.path("expectedName").asText("");
        if (expected.isEmpty() || expected.length() > LocalDocumentStore.MAX_FILENAME_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "缺少原文件名，请刷新文件库后重试");
        }
        synchronized (reports.writeLock()) {
            LocalDocumentStore.Document source = requireOrdinary(id);
            String name = DocumentFileNamePolicy.withExistingExtension(request.path("name"), source.getName());
            if (name.equals(source.getName())) {
                return source;
            }
            if (!expected.equals(source.getName())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "文件名已变更，请刷新文件库后重试");
            }
            return store.rename(source, name);
        }
    }

    /** 同一打开的文件句柄提供内容和长度，复制期间原件写回也不会混用两个版本。@author WangYunL */
    synchronized LocalDocumentStore.Document copy(String id, JsonNode request) throws IOException {
        LocalDocumentStore.Document source;
        synchronized (reports.writeLock()) {
            source = requireOrdinary(id);
        }
        String operation = request.path("operationId").asText("");
        if (!LocalDocumentStore.validId(operation)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "复制操作标识无效");
        }
        String name = DocumentFileNamePolicy.withExistingExtension(request.path("name"), source.getName());
        String identity = "file-copy\n" + SessionIdentity.username() + '\n' + id + '\n' + operation + '\n' + name;
        String resultId = UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8)).toString();
        LocalDocumentStore.Document existing = store.findConversionResult(resultId);
        if (existing != null) {
            return existing;
        }
        try (SeekableByteChannel content = Files.newByteChannel(source.content(), StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            return store.publishIndependentCopy(name, Channels.newInputStream(content), content.size(), resultId);
        }
    }

    /** 原有复制和共享目录复制复用普通文件资格校验。@author WangYunL */
    public LocalDocumentStore.Document requireOrdinary(String id) throws IOException {
        LocalDocumentStore.Document source = store.require(id);
        if (source.isInternal() || reports.isManagedDocument(id)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "此操作仅用于普通文件库");
        }
        return source;
    }
}
