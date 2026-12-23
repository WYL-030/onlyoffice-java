package com.onlyoffice.document.template;

import com.onlyoffice.config.OnlyOfficeProperties;
import com.onlyoffice.document.activity.DocumentActivityStore;
import com.onlyoffice.document.storage.BlankOfficeFiles;
import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.report.ReportDocumentAccess;
import com.onlyoffice.security.SessionIdentity;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** 个人模板基于普通 Office 文件的已保存快照，生成的文档具有独立文件标识。@author WangYunL */
@Service
public class DocumentTemplateLibrary {
    private static final Logger LOG = LoggerFactory.getLogger(DocumentTemplateLibrary.class);
    private final LocalDocumentStore documents;
    private final DocumentTemplateStore templates;
    private final ReportDocumentAccess reportAccess;
    private final long maxFileBytes;

    DocumentTemplateLibrary(LocalDocumentStore documents, DocumentTemplateStore templates,
                            ReportDocumentAccess reportAccess, OnlyOfficeProperties properties) {
        this.documents = documents;
        this.templates = templates;
        this.reportAccess = reportAccess;
        this.maxFileBytes = properties.maxFileSizeBytes();
    }

    List<DocumentTemplateStore.Entry> list() {
        return templates.list(DocumentActivityStore.accountKey(SessionIdentity.username()));
    }

    List<LocalDocumentStore.Document> sources() throws IOException {
        Set<String> managed = reportAccess.managedDocumentIds();
        return documents.list().stream()
            .filter(file -> file.isEditable() && !file.isInternal() && !managed.contains(file.getId()))
            .collect(Collectors.toList());
    }

    /** 在报告锁内确定文件身份并建立快照，磁盘到数据库的复制在锁外进行。@author WangYunL */
    DocumentTemplateStore.Entry capture(String fileId, String requestedName) throws IOException {
        LocalDocumentStore.Document source;
        String name;
        Path snapshot;
        synchronized (reportAccess.writeLock()) {
            source = documents.require(fileId);
            SessionIdentity.requireRead(reportAccess, fileId, source.isInternal());
            if (source.isInternal() || reportAccess.isManagedDocument(fileId)) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "个人模板只能从普通文件库文档添加");
            }
            if (!source.isEditable()) {
                throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "模板支持 DOCX、XLSX 和 PPTX");
            }
            name = BlankOfficeFiles.fileName(requestedName, source.format());
            snapshot = documents.snapshot(source, UUID.randomUUID().toString().replace("-", ""));
        }
        try (InputStream input = Files.newInputStream(snapshot)) {
            long size = Files.size(snapshot);
            if (size > maxFileBytes) {
                throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "模板源文件超过当前文件大小限制");
            }
            DocumentTemplateStore.Entry entry = new DocumentTemplateStore.Entry(UUID.randomUUID().toString(),
                name, source.getFileType(), size, Instant.now());
            templates.insert(DocumentActivityStore.accountKey(SessionIdentity.username()), entry, input);
            return entry;
        } finally {
            try {
                Files.deleteIfExists(snapshot);
            } catch (IOException failure) {
                LOG.warn("模板暂存快照清理失败，应用重启时将再次清理");
            }
        }
    }

    LocalDocumentStore.Document create(String templateId, String name) throws IOException {
        return consume(templateId, SessionIdentity.username(), (entry, input) -> {
            DocumentFormat format = DocumentFormat.fromName(entry.getName());
            return documents.publishIndependentCopy(BlankOfficeFiles.fileName(name, format), input, entry.getSize());
        });
    }

    /** 只有模板所属账号能为该模板建立签名预览的临时文件。@author WangYunL */
    public LocalDocumentStore.Document preview(String templateId, String username, String key) throws IOException {
        return consume(templateId, username, (entry, input) -> documents.temporaryDocument("template-" + entry.getId(),
            entry.getName(), DocumentFormat.fromName(entry.getName()), key, input, entry.getSize()));
    }

    /** 批量填充使用本账号的 Word 模板快照，复用模板内容长度检查。@author WangYunL */
    LocalDocumentStore.Document mergeSnapshot(String templateId, String username, String key, long maxBytes) throws IOException {
        return consume(templateId, username, (entry, input) -> {
            if (DocumentFormat.fromName(entry.getName()) != DocumentFormat.DOCX) {
                throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "批量填充仅支持 Word 模板");
            }
            if (entry.getSize() > maxBytes) {
                throw WordMergePackage.tooLarge();
            }
            return documents.temporaryDocument("merge-template-" + entry.getId(), entry.getName(), DocumentFormat.DOCX,
                key, input, entry.getSize());
        });
    }

    void remove(String id) {
        if (!templates.remove(DocumentActivityStore.accountKey(SessionIdentity.username()), id)) {
            throw missing();
        }
    }

    private <T> T consume(String id, String username, DocumentTemplateStore.ContentReader<T> reader)
        throws IOException {
        T value = templates.read(DocumentActivityStore.accountKey(username), id, reader);
        if (value == null) {
            throw missing();
        }
        return value;
    }

    private static ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "个人模板不存在或已移除");
    }
}
