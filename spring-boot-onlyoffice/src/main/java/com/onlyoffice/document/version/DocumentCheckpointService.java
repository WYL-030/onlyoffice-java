package com.onlyoffice.document.version;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.storage.DocumentDescription;
import com.onlyoffice.document.storage.DocumentDigest;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.report.ReportDocumentAccess;
import com.onlyoffice.security.SessionIdentity;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;

/** 为普通 Office 文件的已保存字节建立可核对的命名快照。@author WangYunL */
@Service
class DocumentCheckpointService {
    private static final int MAX_TITLE = 80;
    private static final int MAX_NOTE = 2000;
    private final LocalDocumentStore store;
    private final ReportDocumentAccess reports;
    private final DocumentRevisionArchive archive;
    private final DocumentCheckpointMetadata metadata;

    DocumentCheckpointService(LocalDocumentStore store, ReportDocumentAccess reports, DocumentRevisionArchive archive,
                              DocumentCheckpointMetadata metadata) {
        this.store = store;
        this.reports = reports;
        this.archive = archive;
        this.metadata = metadata;
    }

    Base base(String id) throws IOException {
        synchronized (reports.writeLock()) {
            LocalDocumentStore.Document file = manageable(id);
            String digest = DocumentDigest.sha256(file.content());
            return new Base(digest, file.getUpdatedAt(), metadata.read(id, digest));
        }
    }

    DocumentCheckpointMetadata.Entry save(String id, String archivedDigest, JsonNode request) throws IOException {
        String digest = archivedDigest == null ? request.path("digest").asText("") : archivedDigest;
        if (!DocumentRevisionArchive.validDigest(digest)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "版本摘要无效");
        }
        Input input = new Input(request);
        synchronized (reports.writeLock()) {
            LocalDocumentStore.Document file = manageable(id);
            if (archivedDigest == null && !digest.equals(DocumentDigest.sha256(file.content()))) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "当前保存版本已变化，请重新读取后标记");
            }
            DocumentCheckpointMetadata.Entry before = metadata.read(id, digest);
            boolean unchanged = before != null && before.title.equals(input.title) && before.note.equals(input.note);
            String revision = before == null ? "" : before.revision;
            if (!unchanged && !revision.equals(input.expected)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "版本标记已更新，请重新读取后修改");
            }
            Path snapshot = archive.archived(file, digest);
            boolean canCapture = archivedDigest == null || snapshot == null && digest.equals(DocumentDigest.sha256(file.content()));
            if (snapshot == null && canCapture) {
                snapshot = archive.retain(file, digest);
            }
            if (snapshot == null || !digest.equals(DocumentDigest.sha256(snapshot))) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "这条记录的原始版本内容当前不可用");
            }
            return unchanged ? before : metadata.write(id, digest, input.title, input.note, SessionIdentity.username());
        }
    }

    private LocalDocumentStore.Document manageable(String id) throws IOException {
        LocalDocumentStore.Document file = store.require(id);
        SessionIdentity.requireRead(reports, id, file.isInternal());
        if (!SessionIdentity.canManageSharedLibrary() || !file.isEditable() || file.isInternal() || reports.isManagedDocument(id)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "当前账号或文件不支持维护共享版本标记");
        }
        file.requireUnlocked();
        return file;
    }

    /** 绑定当前已保存版本的时间、摘要和可能已有的说明。@author WangYunL */
    static final class Base {
        public final String digest;
        public final Instant savedAt;
        public final DocumentCheckpointMetadata.Entry checkpoint;

        Base(String digest, Instant savedAt, DocumentCheckpointMetadata.Entry checkpoint) {
            this.digest = digest;
            this.savedAt = savedAt;
            this.checkpoint = checkpoint;
        }
    }

    /** 标题为单行文本，说明允许换行，轮次用于检测其他人的修改。@author WangYunL */
    private static final class Input {
        final String title;
        final String note;
        final String expected;

        Input(JsonNode json) {
            JsonNode titleNode = json.path("title");
            String value = titleNode.asText("").trim();
            boolean validLength = !value.isEmpty() && value.length() <= MAX_TITLE;
            boolean invalidCharacter = value.codePoints().anyMatch(code -> Character.isISOControl(code)
                || code >= Character.MIN_SURROGATE && code <= Character.MAX_SURROGATE);
            if (!titleNode.isTextual() || !validLength || invalidCharacter) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请输入 1 至 80 个字符的单行版本标记名称");
            }
            title = value;
            note = DocumentDescription.input(json.path("note"));
            JsonNode expectedNode = json.path("expectedRevision");
            expected = expectedNode.asText("");
            boolean validRevision = expected.isEmpty() || LocalDocumentStore.validId(expected);
            if (!expectedNode.isTextual() || !validRevision) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "版本标记轮次无效");
            }
        }
    }
}
