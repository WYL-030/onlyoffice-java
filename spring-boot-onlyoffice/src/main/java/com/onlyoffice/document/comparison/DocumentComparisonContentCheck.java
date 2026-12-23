package com.onlyoffice.document.comparison;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.storage.DocumentDigest;
import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.document.version.DocumentRevisionLibrary;
import com.onlyoffice.report.ReportDocumentAccess;
import com.onlyoffice.security.SessionIdentity;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/** 比较文件库中已选原件的内容摘要，复用普通文件和历史归档的读取权限。@author WangYunL */
@Service
class DocumentComparisonContentCheck {
    private final LocalDocumentStore store;
    private final ReportDocumentAccess access;
    private final DocumentRevisionLibrary revisions;

    DocumentComparisonContentCheck(LocalDocumentStore store, ReportDocumentAccess access, DocumentRevisionLibrary revisions) {
        this.store = store;
        this.access = access;
        this.revisions = revisions;
    }

    Result inspect(JsonNode request) throws IOException {
        Path original = null;
        Path revised = null;
        try {
            synchronized (access.writeLock()) {
                LocalDocumentStore.Document left = source(request.path("originalFileId"), request.path("originalRevisionId"));
                LocalDocumentStore.Document right = source(request.path("revisedFileId"), request.path("revisedRevisionId"));
                if (left.format() != right.format()) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择相同格式的两份文件");
                }
                original = freeze(left);
                revised = freeze(right);
            }
            long leftSize = Files.size(original);
            long rightSize = Files.size(revised);
            boolean match = leftSize == rightSize && DocumentDigest.sha256(original).equals(DocumentDigest.sha256(revised));
            return new Result(leftSize, rightSize, match);
        } finally {
            try {
                remove(original);
            } finally {
                remove(revised);
            }
        }
    }

    private LocalDocumentStore.Document source(JsonNode id, JsonNode revision) throws IOException {
        boolean invalidRevision = !revision.isMissingNode() && !revision.isNull() && !revision.isTextual();
        if (!id.isTextual() || invalidRevision) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "选稿参数无效");
        }
        String digest = revision.asText("");
        LocalDocumentStore.Document file = digest.isEmpty() ? store.require(id.asText()) : revisions.source(id.asText(), digest);
        if (digest.isEmpty()) {
            SessionIdentity.requireRead(access, file.getId(), file.isInternal());
        }
        if (!file.isEditable() && file.format() != DocumentFormat.PDF) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "仅支持比较常用 Office 文件或 PDF");
        }
        return file;
    }

    private Path freeze(LocalDocumentStore.Document file) throws IOException {
        return store.snapshot(file, UUID.randomUUID().toString().replace("-", ""));
    }

    private static void remove(Path snapshot) throws IOException {
        if (snapshot != null) {
            Files.deleteIfExists(snapshot);
        }
    }

    /** 返回内容是否一致及两份实际校验文件的字节数。@author WangYunL */
    static final class Result {
        public final long originalBytes;
        public final long revisedBytes;
        public final boolean match;

        Result(long originalBytes, long revisedBytes, boolean match) {
            this.originalBytes = originalBytes;
            this.revisedBytes = revisedBytes;
            this.match = match;
        }
    }
}
