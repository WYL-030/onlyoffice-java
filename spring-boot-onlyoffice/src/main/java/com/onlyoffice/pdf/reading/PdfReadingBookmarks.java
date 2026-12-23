package com.onlyoffice.pdf.reading;

import com.onlyoffice.document.activity.DocumentActivityStore;
import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.pdf.copy.PdfCopyService;
import com.onlyoffice.report.ReportDocumentAccess;
import com.onlyoffice.security.SessionIdentity;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** 仅给有权读取的普通 PDF 保存个人书签，不改写 PDF 或目录书签。@author WangYunL */
@Service
class PdfReadingBookmarks {
    private static final int MAX_LABEL = 80;
    private final LocalDocumentStore documents;
    private final ReportDocumentAccess access;
    private final PdfReadingBookmarkStore bookmarks;

    PdfReadingBookmarks(LocalDocumentStore documents, ReportDocumentAccess access, PdfReadingBookmarkStore bookmarks) {
        this.documents = documents;
        this.access = access;
        this.bookmarks = bookmarks;
    }

    List<PdfReadingBookmarkStore.Bookmark> list(String id, String revision) throws IOException {
        LocalDocumentStore.Document file = source(id, revision);
        return bookmarks.list(owner(), id, file.getUpdatedAt().toString());
    }

    PdfReadingBookmarkStore.Bookmark save(String id, String revision, int page, String title) throws IOException {
        LocalDocumentStore.Document file = source(id, revision);
        String label = title.trim();
        if (label.length() > MAX_LABEL || label.codePoints().anyMatch(Character::isISOControl)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "书签名称最多 80 字符且不能包含控制字符");
        }
        validatePage(file, revision, page);
        PdfReadingBookmarkStore.Bookmark bookmark = new PdfReadingBookmarkStore.Bookmark(page, label.isEmpty() ? "第 " + page + " 页" : label);
        bookmarks.save(owner(), id, file.getUpdatedAt().toString(), bookmark);
        return bookmark;
    }

    void remove(String id, String revision, int page) throws IOException {
        LocalDocumentStore.Document file = source(id, revision);
        bookmarks.remove(owner(), id, file.getUpdatedAt().toString(), page);
    }

    /** 历史版本上的页号不能误写入同文件的最新版。@author WangYunL */
    private LocalDocumentStore.Document source(String id, String revision) throws IOException {
        LocalDocumentStore.Document file = documents.require(id);
        SessionIdentity.requireRead(access, id, file.isInternal());
        if (file.isInternal() || access.isManagedDocument(id)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "个人书签仅支持普通文件库 PDF");
        }
        if (file.format() != DocumentFormat.PDF) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "个人书签仅支持 PDF");
        }
        Instant expected = PdfCopyService.sourceVersion(revision);
        if (!file.getUpdatedAt().equals(expected)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "PDF 已更新，请重新打开后管理书签");
        }
        return file;
    }

    /** 读取已授权的固定快照确定页数，完成后释放暂存文件。@author WangYunL */
    private void validatePage(LocalDocumentStore.Document file, String revision, int page) throws IOException {
        Path snapshot = documents.snapshot(file, UUID.randomUUID().toString().replace("-", ""));
        try {
            source(file.getId(), revision);
            try (PDDocument pdf = Loader.loadPDF(snapshot.toFile(), IOUtils.createTempFileOnlyStreamCache())) {
                if (page < 1 || page > pdf.getNumberOfPages()) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "书签页码超出 PDF 范围");
                }
            } catch (IOException failure) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "无法读取 PDF 页码，请检查文档内容或打开密码");
            }
        } finally {
            Files.deleteIfExists(snapshot);
        }
    }

    private static String owner() {
        return DocumentActivityStore.accountKey(SessionIdentity.username());
    }
}
