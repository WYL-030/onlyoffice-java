package com.onlyoffice.document.folder;

import com.onlyoffice.document.batch.LibraryFolderZipNames;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.report.ReportDocumentAccess;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.stream.Collectors;

/** 使用已授权的普通文件元数据制作目录清单，限制同时生成的报表数量。@author WangYunL */
@Service
class LibraryFolderInventory {
    private static final int MAX_FILES = 10_000;
    private final LibraryFolderService library;
    private final ReportDocumentAccess reports;
    private final Semaphore capacity = new Semaphore(1);

    LibraryFolderInventory(LibraryFolderService library, ReportDocumentAccess reports) {
        this.library = library;
        this.reports = reports;
    }

    Attachment export(String id) throws IOException {
        if (!capacity.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "正在生成其他目录清单，请稍后重试");
        }
        try {
            LibraryFolderScope scope;
            List<LocalDocumentStore.Document> documents;
            synchronized (reports.writeLock()) {
                scope = library.readScope(id, true);
                documents = library.sharedDocuments().stream()
                    .filter(file -> scope.pathFor(file.getId()) != null)
                    .limit(MAX_FILES + 1L).collect(Collectors.toList());
            }
            if (documents.size() > MAX_FILES) {
                throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "目录清单最多包含 10000 份文件，请选择较小的子目录");
            }
            String name = new LibraryFolderZipNames().allocate(scope.name(), true) + "-目录清单.xlsx";
            return new Attachment(name, LibraryFolderInventoryWorkbook.write(scope, documents));
        } finally {
            capacity.release();
        }
    }

    /** 完整生成后再发送 XLSX，以免失败时返回一份损坏的附件。@author WangYunL */
    static final class Attachment {
        final String filename;
        final byte[] bytes;

        private Attachment(String filename, byte[] bytes) {
            this.filename = filename;
            this.bytes = bytes;
        }
    }
}
