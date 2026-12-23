package com.onlyoffice.document.version;

import com.onlyoffice.config.OnlyOfficeProperties;
import com.onlyoffice.document.storage.BlankOfficeFiles;
import com.onlyoffice.document.storage.DocumentDigest;
import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.editor.EditorSessions;
import com.onlyoffice.report.ReportDocumentAccess;
import com.onlyoffice.security.SessionIdentity;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** 将离线文件安全地发布为同版本族的新文档，老文件和现有编辑回调仍沿用原流程。@author WangYunL */
@Service
class DocumentVersionUploadService {
    private static final int MAX_NOTE_LENGTH = 200;
    private static final char LINE_FEED = '\n';
    private final LocalDocumentStore store;
    private final DocumentRevisionArchive archive;
    private final ReportDocumentAccess reports;
    private final EditorSessions sessions;
    private final OnlyOfficeProperties properties;

    DocumentVersionUploadService(LocalDocumentStore store, DocumentRevisionArchive archive, ReportDocumentAccess reports,
                                 EditorSessions sessions, OnlyOfficeProperties properties) {
        this.store = store;
        this.archive = archive;
        this.reports = reports;
        this.sessions = sessions;
        this.properties = properties;
    }

    /** 返回已保存原稿的 SHA-256 和当前编辑状态供上传确认使用。@author WangYunL */
    Map<String, Object> base(String id) throws IOException {
        synchronized (reports.writeLock()) {
            LocalDocumentStore.Document document = ordinary(id);
            document.requireUnlocked();
            Map<String, Object> result = new LinkedHashMap<>(4);
            result.put("document", document);
            result.put("digest", DocumentDigest.sha256(document.content()));
            result.put("editing", sessions.hasActiveEditor(id));
            result.put("maxBytes", properties.maxFileSizeBytes());
            return result;
        }
    }

    LocalDocumentStore.Document upload(String id, String expected, String operation, String name, String note,
                                      MultipartFile upload) throws IOException {
        LocalDocumentStore.Document current = ordinary(id);
        if (!DocumentRevisionArchive.validDigest(expected) || !LocalDocumentStore.validId(operation)) {
            throw invalid("缺少已确认的原稿版本或上传标识");
        }
        String inputName = uploadName(upload.getOriginalFilename(), current.format());
        String resultName = BlankOfficeFiles.fileName(name, current.format());
        String remark = cleanNote(note);
        checkSize(upload.getSize());
        Path staged = Files.createTempFile("office-version-upload-", ".ooxml");
        try {
            upload.transferTo(staged);
            long size = Files.size(staged);
            if (size != upload.getSize()) {
                throw invalid("收到的版本文件不完整");
            }
            store.validateOfficeSource(staged, current.format());
            String digest = DocumentDigest.sha256(staged);
            synchronized (reports.writeLock()) {
                current = ordinary(id);
                String owner = SessionIdentity.username();
                String resultId = resultId(owner, id, operation);
                UploadedDocumentVersion uploaded = new UploadedDocumentVersion(current, expected, digest, size, owner,
                    resultName, inputName, remark);
                return commit(staged, current, uploaded, resultId);
            }
        } finally {
            Files.deleteIfExists(staged);
        }
    }

    private LocalDocumentStore.Document commit(Path staged, LocalDocumentStore.Document current, UploadedDocumentVersion upload,
                                               String resultId) throws IOException {
        LocalDocumentStore.Document existing = store.findConversionResult(resultId);
        if (existing != null) {
            UploadedDocumentVersion recorded = existing.uploaded();
            if (recorded != null && recorded.sameUpload(upload)) {
                return existing;
            }
            throw conflict("该次上传标识已绑定另一份版本，请重新选择文件");
        }
        current.requireUnlocked();
        if (sessions.hasActiveEditor(current.getId())) {
            throw conflict("原稿正在在线编辑或保存，请确认保存后再上传");
        }
        if (!upload.sourceDigest.equals(DocumentDigest.sha256(current.content()))) {
            throw conflict("原稿内容已更新，请重新检查基线后上传");
        }
        if (upload.digest.equals(upload.sourceDigest)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "上传文件和已保存的原稿内容相同");
        }
        archive.retain(current, upload.sourceDigest);
        try (InputStream input = Files.newInputStream(staged)) {
            return store.publishUploadedVersion(current, input, resultId, upload);
        }
    }

    private LocalDocumentStore.Document ordinary(String id) throws IOException {
        LocalDocumentStore.Document document = store.require(id);
        SessionIdentity.requireRead(reports, id, document.isInternal());
        if (document.isInternal() || reports.isManagedDocument(id)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "报告与内部文件请通过业务流程生成新版本");
        }
        if (!document.isEditable()) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "本地上传版本支持 DOCX、XLSX 和 PPTX");
        }
        return document;
    }

    private void checkSize(long size) {
        if (size <= 0) {
            throw invalid("请选择一个非空文件");
        }
        if (size > properties.maxFileSizeBytes()) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "上传的版本文件超过大小限制");
        }
    }

    private static String uploadName(String raw, DocumentFormat expected) {
        String path = raw == null ? "" : raw.replace('\\', '/');
        String file = path.substring(path.lastIndexOf('/') + 1).trim();
        if (file.isEmpty() || file.length() > LocalDocumentStore.MAX_FILENAME_LENGTH || file.codePoints().anyMatch(Character::isISOControl)) {
            throw invalid("上传文件名为空、过长或包含控制字符");
        }
        if (DocumentFormat.fromName(file) != expected) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "上传文件的扩展名必须和原稿一致");
        }
        return file;
    }

    private static String cleanNote(String value) {
        String note = value.replace("\r\n", "\n").trim();
        boolean invalidControl = note.codePoints().anyMatch(code -> code != LINE_FEED && Character.isISOControl(code));
        if (note.length() > MAX_NOTE_LENGTH || invalidControl) {
            throw invalid("版本说明应为不超过 200 字符的文字");
        }
        return note;
    }

    private static String resultId(String owner, String fileId, String operation) {
        String identity = "upload-version\n" + owner + '\n' + fileId + '\n' + operation;
        return UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8)).toString();
    }

    private static ResponseStatusException invalid(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }

    private static ResponseStatusException conflict(String reason) {
        return new ResponseStatusException(HttpStatus.CONFLICT, reason);
    }
}
