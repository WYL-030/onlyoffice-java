package com.onlyoffice.document.storage;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.report.ReportDocumentAccess;
import com.onlyoffice.security.SessionIdentity;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.UUID;

/** 文件属性与共享说明供普通文件库读取，说明由共享库管理账号修改。@author WangYunL */
@Service
class DocumentFileDetails {
    private final LocalDocumentStore store;
    private final DocumentFileManagement files;
    private final ReportDocumentAccess reports;

    DocumentFileDetails(LocalDocumentStore store, DocumentFileManagement files, ReportDocumentAccess reports) {
        this.store = store;
        this.files = files;
        this.reports = reports;
    }

    Details read(String id) throws IOException {
        synchronized (reports.writeLock()) {
            LocalDocumentStore.Document file = files.requireOrdinary(id);
            SessionIdentity.requireRead(reports, id, file.isInternal());
            return new Details(file, store.readDescription(file), SessionIdentity.canManageSharedLibrary());
        }
    }

    Details update(String id, JsonNode request) throws IOException {
        if (!SessionIdentity.canManageSharedLibrary()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "当前账号无权修改共享文件说明");
        }
        String text = DocumentDescription.input(request.path("description"));
        JsonNode revision = request.path("expectedRevision");
        validateRevision(revision);
        synchronized (reports.writeLock()) {
            LocalDocumentStore.Document file = files.requireOrdinary(id);
            DocumentDescription current = store.readDescription(file);
            if (current.text.equals(text)) {
                return new Details(file, current, true);
            }
            if (!current.revision.equals(revision.asText())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "文件说明已被更新，请重新读取最新说明");
            }
            DocumentDescription changed = DocumentDescription.changed(text);
            store.setDescription(file, changed);
            return new Details(file, changed, true);
        }
    }

    /** 在文件状态锁内取得保存版本，校验值计算在锁外读取稳定快照。@author WangYunL */
    Checksum checksum(String id) throws IOException {
        LocalDocumentStore.Document file;
        Path snapshot;
        synchronized (reports.writeLock()) {
            file = files.requireOrdinary(id);
            SessionIdentity.requireRead(reports, id, file.isInternal());
            snapshot = store.snapshot(file, UUID.randomUUID().toString().replace("-", ""));
        }
        try {
            return new Checksum(DocumentDigest.sha256(snapshot), file.getUpdatedAt(), Files.size(snapshot));
        } finally {
            Files.deleteIfExists(snapshot);
        }
    }

    private static void validateRevision(JsonNode revision) {
        boolean text = revision.isTextual();
        boolean validValue = revision.asText().isEmpty() || LocalDocumentStore.validId(revision.asText());
        if (!text || !validValue) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "缺少有效的文件说明轮次");
        }
    }

    /** 说明仅在详情接口返回，日常列表继续使用原有文件投影。@author WangYunL */
    static final class Details {
        public final LocalDocumentStore.Document document;
        public final DocumentDescription description;
        public final boolean canEditDescription;

        private Details(LocalDocumentStore.Document document, DocumentDescription description, boolean canEditDescription) {
            this.document = document;
            this.description = description;
            this.canEditDescription = canEditDescription;
        }
    }

    /** 本次计算对应的保存时间、字节数及 SHA-256。@author WangYunL */
    static final class Checksum {
        public final String sha256;
        public final Instant sourceUpdatedAt;
        public final long size;

        private Checksum(String sha256, Instant sourceUpdatedAt, long size) {
            this.sha256 = sha256;
            this.sourceUpdatedAt = sourceUpdatedAt;
            this.size = size;
        }
    }
}
