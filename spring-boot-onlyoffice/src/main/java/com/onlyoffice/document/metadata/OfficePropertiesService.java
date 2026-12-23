package com.onlyoffice.document.metadata;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.storage.DocumentDigest;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.report.ReportDocumentAccess;
import com.onlyoffice.security.SessionIdentity;
import com.onlyoffice.web.DownloadResponses;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import javax.servlet.http.HttpServletResponse;

/** 绑定原始 Office 快照、读取权限和单次清理选择。@author WangYunL */
@Service
class OfficePropertiesService {
    private static final String REVISION = "revision";
    private final LocalDocumentStore store;
    private final ReportDocumentAccess access;

    OfficePropertiesService(LocalDocumentStore store, ReportDocumentAccess access) {
        this.store = store;
        this.access = access;
    }

    OfficePropertiesPackage.Summary inspect(String id) throws IOException {
        LocalDocumentStore.Document file = source(id);
        Path path = snapshot(file);
        try (OfficePropertiesPackage office = open(path)) {
            return office.summary(DocumentDigest.sha256(path));
        } finally {
            Files.deleteIfExists(path);
        }
    }

    void download(String id, JsonNode options, HttpServletResponse response) throws IOException {
        try (Copy copy = createCopy(id, options.path(REVISION).asText(), selected(options.path("fields")))) {
            DownloadResponses.sendAttachment(response, copy.name, copy.mediaType, copy.path);
        }
    }

    /** 单份和批量下载共用权限、版本、签名和清理结果的检查。@author WangYunL */
    Copy createCopy(String id, String revision, Set<String> fields) throws IOException {
        LocalDocumentStore.Document file = source(id);
        Path path = snapshot(file);
        Path output = null;
        try (OfficePropertiesPackage office = open(path)) {
            OfficePropertiesPackage.Summary summary = office.summary(DocumentDigest.sha256(path));
            if (!summary.revision.equals(revision)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "文件已变更，请重新检查属性");
            }
            if (summary.signed) {
                throw new ResponseStatusException(HttpStatus.LOCKED, "文件含包级数字签名，修改属性会使签名失效");
            }
            output = Files.createTempFile(path.getParent(), "office-clean-", ".snapshot");
            office.clean(output, fields);
            try (OfficePropertiesPackage verified = open(output)) {
                if (verified.summary("").fields.stream().anyMatch(field -> fields.contains(field.key))) {
                    throw new IOException("副本仍含待清理属性");
                }
            }
            String stem = file.getName().substring(0, file.getName().lastIndexOf('.'));
            Copy copy = new Copy(stem + "-属性清理." + file.getFileType(), file.format().mediaType(), output);
            output = null;
            return copy;
        } finally {
            try {
                Files.deleteIfExists(path);
            } finally {
                if (output != null) {
                    Files.deleteIfExists(output);
                }
            }
        }
    }

    static Set<String> selected(JsonNode input) {
        if (!input.isArray() || input.size() < 1 || input.size() > OfficePropertiesPackage.Field.values().length) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择要清理的属性");
        }
        Set<String> fields = new LinkedHashSet<>();
        for (JsonNode item : input) {
            if (!item.isTextual() || !OfficePropertiesPackage.supported(item.textValue())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "包含不支持清理的属性");
            }
            fields.add(item.textValue());
        }
        return fields;
    }

    /** 调用方在发送单件附件或写入归档后释放副本。@author WangYunL */
    static final class Copy implements AutoCloseable {
        final String name;
        final String mediaType;
        final Path path;

        Copy(String name, String mediaType, Path path) {
            this.name = name;
            this.mediaType = mediaType;
            this.path = path;
        }

        @Override
        public void close() throws IOException {
            Files.deleteIfExists(path);
        }
    }

    private LocalDocumentStore.Document source(String id) throws IOException {
        LocalDocumentStore.Document file = store.require(id);
        SessionIdentity.requireRead(access, id, file.isInternal());
        switch (file.format()) {
            case DOCX:
            case XLSX:
            case PPTX:
                return file;
            default:
                throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "属性清理支持 DOCX、XLSX 和 PPTX");
        }
    }

    private Path snapshot(LocalDocumentStore.Document file) throws IOException {
        return store.snapshot(file, UUID.randomUUID().toString().replace("-", ""));
    }

    private static OfficePropertiesPackage open(Path path) {
        try {
            return new OfficePropertiesPackage(path);
        } catch (IOException failure) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Office 属性无法读取，请检查文件格式及完整性");
        }
    }
}
