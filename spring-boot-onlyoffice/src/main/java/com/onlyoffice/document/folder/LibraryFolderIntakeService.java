package com.onlyoffice.document.folder;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.config.OnlyOfficeProperties;
import com.onlyoffice.document.csv.CsvExcelImportColumns;
import com.onlyoffice.document.csv.CsvExcelImportSource;
import com.onlyoffice.document.csv.CsvExcelImportWriter;
import com.onlyoffice.document.storage.BlankOfficeFiles;
import com.onlyoffice.document.storage.DocumentDigest;
import com.onlyoffice.document.storage.DocumentFileManagement;
import com.onlyoffice.document.storage.DocumentFileNamePolicy;
import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.report.ReportDocumentAccess;
import com.onlyoffice.security.SessionIdentity;
import com.onlyoffice.word.creation.MarkdownWordRequest;
import com.onlyoffice.word.creation.MarkdownWordWriter;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.Channels;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Set;
import java.util.UUID;

/** 让普通文档在原子发布前已有确定目录，失败时撤回未发布文件的归属。@author WangYunL */
@Service
public class LibraryFolderIntakeService {
    private final LibraryFolderStore folders;
    private final LocalDocumentStore documents;
    private final ReportDocumentAccess reports;
    private final BlankOfficeFiles blanks;
    private final OnlyOfficeProperties properties;
    private final DocumentFileManagement fileManagement;

    LibraryFolderIntakeService(LibraryFolderStore folders, LocalDocumentStore documents, ReportDocumentAccess reports,
                               BlankOfficeFiles blanks, OnlyOfficeProperties properties, DocumentFileManagement fileManagement) {
        this.folders = folders;
        this.documents = documents;
        this.reports = reports;
        this.blanks = blanks;
        this.properties = properties;
        this.fileManagement = fileManagement;
    }

    /** 每项使用文件原名、内容及请求标识确定发布身份，重试不产生重复文件。@author WangYunL */
    LocalDocumentStore.Document upload(String folder, String operation, MultipartFile file) throws IOException {
        requireAuthority();
        String name = LocalDocumentStore.fileName(file.getOriginalFilename());
        DocumentFormat.fromName(name);
        LibraryFolderRequests.uuid(operation);
        validateSize(file.getSize());
        Path staged = Files.createTempFile("office-folder-upload-", ".tmp");
        try {
            file.transferTo(staged);
            long size = Files.size(staged);
            if (size != file.getSize()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "收到的上传文件不完整");
            }
            String id = resultId(folder, operation, "upload", name, DocumentDigest.sha256(staged));
            try (InputStream input = Files.newInputStream(staged)) {
                return publish(folder, id, name, input, size);
            }
        } finally {
            Files.deleteIfExists(staged);
        }
    }

    LocalDocumentStore.Document blank(String folder, JsonNode request) throws IOException {
        requireAuthority();
        String operation = LibraryFolderRequests.uuid(request.path("operationId").asText());
        DocumentFormat format = BlankOfficeFiles.blankFormat(request.path("fileType").asText());
        String name = BlankOfficeFiles.fileName(request.path("name").asText(), format);
        String id = resultId(folder, operation, "blank", name, format.extension());
        synchronized (reports.writeLock()) {
            LocalDocumentStore.Document existing = documents.findConversionResult(id);
            if (existing != null) {
                return existing;
            }
        }
        byte[] bytes = blanks.write(format);
        try (InputStream input = new ByteArrayInputStream(bytes)) {
            return publish(folder, id, name, input, bytes.length);
        }
    }

    /** Markdown 新建沿用独立文档发布和共享目录权限，重复请求使用同一结果标识。@author WangYunL */
    public LocalDocumentStore.Document markdown(MarkdownWordRequest request) throws IOException {
        return generated(request.folder, request.operationId, "markdown-word", request.name, DocumentDigest.sha256(request.text),
            () -> MarkdownWordWriter.write(request.text));
    }

    /** CSV 导入与正文新建共用发布权限和重试语义。@author WangYunL */
    public LocalDocumentStore.Document csvWorkbook(String folder, String operation, String name, CsvExcelImportSource source,
                                            Set<Integer> numeric, boolean header, CsvExcelImportColumns columns) throws IOException {
        String identity = source.fingerprint + "\n" + header + "\n" + numeric + columns.identitySuffix();
        return generated(folder, operation, "csv-workbook", name, DocumentDigest.sha256(identity),
            () -> CsvExcelImportWriter.write(source, numeric, header, columns));
    }

    private LocalDocumentStore.Document generated(String folder, String operation, String mode, String name,
                                                   String identity, GeneratedFile generator) throws IOException {
        boolean atRoot = LibraryFolderStore.ROOT.equals(folder);
        if (!atRoot) {
            requireAuthority();
        }
        String id = resultId(folder, operation, mode, name, identity);
        synchronized (reports.writeLock()) {
            LocalDocumentStore.Document existing = documents.findConversionResult(id);
            if (existing != null) {
                return existing;
            }
        }
        byte[] bytes = generator.write();
        validateSize(bytes.length);
        try (InputStream input = new ByteArrayInputStream(bytes)) {
            if (!atRoot) {
                return publish(folder, id, name, input, bytes.length);
            }
            synchronized (reports.writeLock()) {
                LocalDocumentStore.Document existing = documents.findConversionResult(id);
                return existing == null ? documents.publishIndependentCopy(name, input, bytes.length, id) : existing;
            }
        }
    }

    /** 生成器直到校验权限和复用结果后才运行。@author WangYunL */
    private interface GeneratedFile {
        /**
         * 生成完整的可发布文件，不写入文件库。
         *
         * @return 生成文件的字节
         * @throws IOException 文件生成失败
         * @author WangYunL
         */
        byte[] write() throws IOException;
    }

    /** 将已保存的普通文件作为独立副本发布到目标目录，重试沿用相同副本标识。@author WangYunL */
    LocalDocumentStore.Document copy(String folder, JsonNode request) throws IOException {
        requireAuthority();
        String sourceId = LibraryFolderRequests.uuid(request.path("sourceId").asText());
        String operation = LibraryFolderRequests.uuid(request.path("operationId").asText());
        synchronized (reports.writeLock()) {
            LocalDocumentStore.Document source = fileManagement.requireOrdinary(sourceId);
            String name = DocumentFileNamePolicy.withExistingExtension(request.path("name"), source.getName());
            String id = resultId(folder, operation, "copy", name, sourceId);
            LocalDocumentStore.Document existing = documents.findConversionResult(id);
            if (existing != null) {
                return existing;
            }
            return publishCopiedFile(folder, source, name, id);
        }
    }

    /** 单份及批量复制共用原件句柄与目录发布流程，调用方已持有文件写入锁。@author WangYunL */
    LocalDocumentStore.Document publishCopiedFile(String folder, LocalDocumentStore.Document source, String name, String id) throws IOException {
        try (SeekableByteChannel content = Files.newByteChannel(source.content(), StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            return publish(folder, id, name, Channels.newInputStream(content), content.size());
        }
    }

    /** 打印设置副本发布到原件所在目录，同一保存请求可安全重试。@author WangYunL */
    public LocalDocumentStore.Document publishPrintLayoutCopy(String sourceId, String operation, String name, Path staged) throws IOException {
        requireAuthority();
        LibraryFolderRequests.uuid(operation);
        long bytes = Files.size(staged);
        validateSize(bytes);
        synchronized (reports.writeLock()) {
            fileManagement.requireOrdinary(sourceId);
            String folder = folders.locked(() -> folders.locations().getOrDefault(sourceId, LibraryFolderStore.ROOT));
            String id = resultId(LibraryFolderStore.ROOT, operation, "print-layout-copy", name, sourceId);
            try (InputStream input = Files.newInputStream(staged)) {
                if (LibraryFolderStore.ROOT.equals(folder)) {
                    return documents.publishIndependentCopy(name, input, bytes, id);
                }
                return publish(folder, id, name, input, bytes);
            }
        }
    }

    private LocalDocumentStore.Document publish(String folder, String id, String name, InputStream input, long size) throws IOException {
        synchronized (reports.writeLock()) {
            LocalDocumentStore.Document existing = documents.findConversionResult(id);
            if (existing != null) {
                return existing;
            }
            folders.locked(() -> {
                new LibraryFolderTree(folders.folders()).require(folder);
                String reserved = folders.locations().get(id);
                if (reserved == null) {
                    folders.place(id, LibraryFolderStore.ROOT, folder);
                } else if (!reserved.equals(folder)) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "该次文件发布已绑定其他目录");
                }
                return null;
            });
            try {
                return documents.publishIndependentCopy(name, input, size, id);
            } catch (IOException | RuntimeException failure) {
                releaseUnusedReservation(folder, id, failure);
                throw failure;
            }
        }
    }

    private void releaseUnusedReservation(String folder, String id, Exception originalFailure) {
        if (documents.containsStored(id)) {
            return;
        }
        try {
            folders.locked(() -> {
                folders.releaseReservation(id, folder);
                return null;
            });
        } catch (RuntimeException cleanupFailure) {
            originalFailure.addSuppressed(cleanupFailure);
        }
    }

    private String resultId(String folder, String operation, String mode, String name, String contentKey) {
        String value = String.join("\n", "library-folder-intake", SessionIdentity.username(), folder, operation, mode, name, contentKey);
        return UUID.nameUUIDFromBytes(value.getBytes(StandardCharsets.UTF_8)).toString();
    }

    private void validateSize(long size) {
        if (size < 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择非空文件");
        }
        if (size > properties.maxFileSizeBytes()) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "文件超过大小限制");
        }
    }

    /** 上传、新建和复制共用目录发布权限。@author WangYunL */
    public static void requireAuthority() {
        if (!SessionIdentity.canManageSharedLibrary()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "当前账号无法直接向共享文件夹添加文件");
        }
    }
}
