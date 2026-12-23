package com.onlyoffice.document.batch;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.onlyoffice.document.folder.LibraryFolderService;
import com.onlyoffice.document.folder.LibraryFolderStore;
import com.onlyoffice.document.storage.DocumentDigest;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.report.ReportDocumentAccess;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** 冻结目录关系与原始文件字节，在发送前完成整目录归档。@author WangYunL */
@Service
public final class LibraryFolderArchive {
    static final int MAX_FILES = 200;
    private static final long MAX_BYTES = 200L * 1024 * 1024;
    private final Semaphore transfer = new Semaphore(1);
    private final LibraryFolderStore folders;
    private final LibraryFolderService library;
    private final LocalDocumentStore documents;
    private final ReportDocumentAccess reports;
    private final DocumentBatchArchive archives;

    LibraryFolderArchive(LibraryFolderStore folders, LibraryFolderService library, LocalDocumentStore documents,
                         ReportDocumentAccess reports, DocumentBatchArchive archives) {
        this.folders = folders;
        this.library = library;
        this.documents = documents;
        this.reports = reports;
        this.archives = archives;
    }

    /** 可在归档中附上与工作台校验器兼容的校验清单。@author WangYunL */
    public Archive build(String id, boolean includeChecksums) throws IOException {
        if (!transfer.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "其他文件夹正在下载，请稍后重试");
        }
        Map<String, Path> sources = new LinkedHashMap<>();
        Path zip = null;
        boolean ready = false;
        try {
            LibraryFolderArchivePlan plan;
            synchronized (reports.writeLock()) {
                plan = folders.locked(() -> new LibraryFolderArchivePlan(id, folders.folders(), folders.locations(), includeChecksums));
                snapshotFiles(plan, sources);
            }
            zip = documents.newFolderArchive();
            write(zip, plan, sources, includeChecksums);
            Archive result = new Archive(zip, plan.attachmentName());
            ready = true;
            return result;
        } finally {
            sources.values().forEach(archives::remove);
            if (!ready) {
                if (zip != null) {
                    archives.remove(zip);
                }
                transfer.release();
            }
        }
    }

    /** 优先检查元数据大小，实际快照仍复核，避免生成部分文件的压缩包。@author WangYunL */
    private void snapshotFiles(LibraryFolderArchivePlan plan, Map<String, Path> sources) throws IOException {
        long totalBytes = 0;
        for (LocalDocumentStore.Document file : library.sharedDocuments()) {
            String path = plan.filePath(file);
            if (path == null) {
                continue;
            }
            if (sources.size() >= MAX_FILES) {
                throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "文件夹及子目录合计最多下载 200 个文件");
            }
            checkSize(file.getSize(), totalBytes);
            Path snapshot = documents.snapshot(file, UUID.randomUUID().toString().replace("-", ""));
            sources.put(path, snapshot);
            long size = Files.size(snapshot);
            checkSize(size, totalBytes);
            totalBytes += size;
        }
    }

    private static void checkSize(long size, long totalBytes) {
        if (size > MAX_BYTES - totalBytes) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "文件夹及子目录内文件总大小超过 200 MB");
        }
    }

    private static void write(Path target, LibraryFolderArchivePlan plan, Map<String, Path> sources, boolean includeChecksums)
        throws IOException {
        List<String> directories = plan.directoryPaths();
        if (includeChecksums && sources.isEmpty()) {
            throw BatchChecksumManifest.invalid("空文件夹没有文件可生成校验清单");
        }
        if (includeChecksums && directories.size() > BatchChecksumVerifier.MAX_DIRECTORIES) {
            throw BatchChecksumManifest.invalid("目录数量超过校验上限，请分目录下载");
        }
        StringBuilder manifest = includeChecksums ? new StringBuilder() : null;
        try (ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(target)), StandardCharsets.UTF_8)) {
            zip.setLevel(Deflater.NO_COMPRESSION);
            for (String directory : directories) {
                zip.putNextEntry(new ZipEntry(directory));
                zip.closeEntry();
            }
            for (Map.Entry<String, Path> file : sources.entrySet()) {
                zip.putNextEntry(new ZipEntry(file.getKey()));
                if (manifest == null) {
                    Files.copy(file.getValue(), zip);
                } else {
                    // 摘要对应实际写入 ZIP 的快照字节和归档路径。@author WangYunL
                    manifest.append(DocumentDigest.copySha256(file.getValue(), zip))
                        .append(DocumentBatchArchive.CHECKSUM_SEPARATOR).append(file.getKey()).append('\n');
                }
                zip.closeEntry();
            }
            if (manifest != null) {
                byte[] bytes = manifest.toString().getBytes(StandardCharsets.UTF_8);
                if (bytes.length > BatchChecksumVerifier.MAX_MANIFEST) {
                    throw BatchChecksumManifest.invalid("校验清单过大，请分目录下载");
                }
                zip.putNextEntry(new ZipEntry(DocumentBatchArchive.CHECKSUMS));
                zip.write(bytes);
                zip.closeEntry();
            }
        }
    }

    /** 响应完成或客户端断开后，释放本次下载的归档与并发占用。@author WangYunL */
    public final class Archive implements AutoCloseable {
        /** 目录归档的临时路径，仅供内部处理，不写入 JSON。@author WangYunL 2026-12-23 */
        @JsonIgnore
        public final Path path;
        @JsonIgnore
        public final String filename;

        private Archive(Path path, String filename) {
            this.path = path;
            this.filename = filename;
        }

        @Override
        public void close() {
            try {
                archives.remove(path);
            } finally {
                transfer.release();
            }
        }
    }
}
