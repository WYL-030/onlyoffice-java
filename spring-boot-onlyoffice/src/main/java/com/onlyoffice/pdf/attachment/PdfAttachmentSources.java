package com.onlyoffice.pdf.attachment;

import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.pdf.page.PdfPagePlan;
import com.onlyoffice.report.ReportDocumentAccess;
import com.onlyoffice.security.SessionIdentity;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** 解析并冻结已授权附件，版本或容量校验失败时清理整个临时选集。@author WangYunL */
@Service
class PdfAttachmentSources {
    private static final Logger LOG = LoggerFactory.getLogger(PdfAttachmentSources.class);
    private static final long MIB = 1024L * 1024;
    private static final long MAX_FILE = 16 * MIB;
    private static final long MAX_TOTAL = 32 * MIB;
    private final LocalDocumentStore documents;
    private final ReportDocumentAccess reports;

    PdfAttachmentSources(LocalDocumentStore documents, ReportDocumentAccess reports) {
        this.documents = documents;
        this.reports = reports;
    }

    List<LocalDocumentStore.Document> list(String baseId) throws IOException {
        requirePdf(baseId);
        Set<String> managed = reports.managedDocumentIds();
        return documents.list().stream().filter(item -> !item.getId().equals(baseId) && !item.isInternal())
            .filter(item -> !managed.contains(item.getId()) && item.getSize() <= MAX_FILE)
            .collect(Collectors.toList());
    }

    Snapshots capture(String baseId, List<PdfAttachmentRequest.Entry> entries) throws IOException {
        Snapshots snapshots = new Snapshots();
        boolean ready = false;
        try {
            long total = 0;
            synchronized (reports.writeLock()) {
                requirePdf(baseId);
                for (PdfAttachmentRequest.Entry entry : entries) {
                    if (baseId.equals(entry.id)) {
                        throw PdfPagePlan.invalid("不能把原 PDF 作为自身附件");
                    }
                    LocalDocumentStore.Document file = ordinary(entry.id);
                    if (!file.getUpdatedAt().equals(entry.updatedAt)) {
                        throw new ResponseStatusException(HttpStatus.CONFLICT, "附件文件已更新，请重新读取文件列表");
                    }
                    verifySize(file.getSize(), total);
                    Path path = documents.snapshot(file, UUID.randomUUID().toString().replace("-", ""));
                    snapshots.entries.add(new Snapshot(file, path, entry.description));
                    long size = Files.size(path);
                    verifySize(size, total);
                    total += size;
                }
            }
            ready = true;
            return snapshots;
        } finally {
            if (!ready) {
                snapshots.close();
            }
        }
    }

    private void requirePdf(String id) throws IOException {
        if (ordinary(id).format() != DocumentFormat.PDF) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "仅能在 PDF 副本中添加附件");
        }
    }

    private LocalDocumentStore.Document ordinary(String id) throws IOException {
        LocalDocumentStore.Document file = documents.require(id);
        SessionIdentity.requireRead(reports, id, file.isInternal());
        if (file.isInternal() || reports.isManagedDocument(id)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "仅可使用普通文件库文件作为附件");
        }
        return file;
    }

    private static void verifySize(long bytes, long preceding) {
        if (bytes > MAX_FILE || preceding + bytes > MAX_TOTAL) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "单个附件最多 16 MiB，所选附件合计最多 32 MiB");
        }
    }

    /** 在 PDF 写出期间保留同一份附件字节。@author WangYunL */
    static final class Snapshot {
        final LocalDocumentStore.Document document;
        final Path path;
        final String description;

        Snapshot(LocalDocumentStore.Document document, Path path, String description) {
            this.document = document;
            this.path = path;
            this.description = description;
        }
    }

    /** 关闭后释放整个附件快照选集。@author WangYunL */
    static final class Snapshots implements AutoCloseable {
        final List<Snapshot> entries = new ArrayList<>();

        @Override
        public void close() {
            for (Snapshot snapshot : entries) {
                try {
                    Files.deleteIfExists(snapshot.path);
                } catch (IOException failure) {
                    LOG.warn("未能立即清理 PDF 附件快照");
                }
            }
        }
    }
}
