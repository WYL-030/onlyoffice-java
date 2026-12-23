package com.onlyoffice.pdf.inspection;

import com.onlyoffice.config.OnlyOfficeProperties;
import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.report.ReportDocumentAccess;
import com.onlyoffice.security.SessionIdentity;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.Semaphore;

/** 只读检查使用与预览一致的已保存 PDF 版本。@author WangYunL */
@Service
class PdfReadOnlyInspection {
    private final LocalDocumentStore documents;
    private final ReportDocumentAccess reports;
    private final OnlyOfficeProperties properties;
    private final Semaphore processing = new Semaphore(1);

    PdfReadOnlyInspection(LocalDocumentStore documents, ReportDocumentAccess reports, OnlyOfficeProperties properties) {
        this.documents = documents;
        this.reports = reports;
        this.properties = properties;
    }

    <T> T inspect(String id, Instant updatedAt, String purpose, Reader<T> reader) throws IOException {
        LocalDocumentStore.Document file = documents.require(id);
        SessionIdentity.requireRead(reports, id, file.isInternal());
        if (file.format() != DocumentFormat.PDF) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, purpose + "检查仅支持 PDF");
        }
        requireVersion(file, updatedAt);
        if (!processing.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "已有 PDF 正在执行只读检查");
        }
        try {
            Path snapshot = documents.snapshot(file, UUID.randomUUID().toString().replace("-", ""));
            try {
                requireVersion(documents.require(id), updatedAt);
                return read(snapshot, purpose, reader);
            } finally {
                Files.deleteIfExists(snapshot);
            }
        } finally {
            processing.release();
        }
    }

    private <T> T read(Path snapshot, String purpose, Reader<T> reader) throws IOException {
        long size = Files.size(snapshot);
        if (size > properties.maxFileSizeBytes()) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "PDF 超过文件库大小上限");
        }
        try (PDDocument pdf = Loader.loadPDF(snapshot.toFile(), IOUtils.createTempFileOnlyStreamCache())) {
            return reader.read(pdf, size);
        } catch (InvalidPasswordException failure) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "此 PDF 需要打开密码，暂时无法读取" + purpose);
        } catch (IOException | IllegalArgumentException failure) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "暂时无法读取此 PDF 的" + purpose, failure);
        }
    }

    private static void requireVersion(LocalDocumentStore.Document file, Instant expected) {
        if (!file.getUpdatedAt().equals(expected)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "来源 PDF 已更新，请刷新后重试");
        }
    }

    /** 在只读 PDF 和实际快照长度上执行专项检查。@author WangYunL */
    @FunctionalInterface
    interface Reader<T> {
        /**
         * 读取 PDF 专项检查结果。
         *
         * @param document 已授权的 PDF 快照
         * @param size 实际快照字节数
         * @return 检查结果
         * @throws IOException PDF 结构读取失败
         */
        T read(PDDocument document, long size) throws IOException;
    }
}
