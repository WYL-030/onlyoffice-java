package com.onlyoffice.pdf.annotation;

import com.onlyoffice.config.OnlyOfficeProperties;
import com.onlyoffice.document.storage.BlankOfficeFiles;
import com.onlyoffice.document.storage.DocumentDigest;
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
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.Semaphore;

/** 校验批注副本并补齐外观，再以独立文件发布到普通文件库。@author WangYunL */
@Service
class PdfAnnotationCopies {
    private static final long MAX_BYTES = 64L * 1024 * 1024;
    private static final int MAX_PAGES = 300;
    private final LocalDocumentStore documents;
    private final ReportDocumentAccess reports;
    private final OnlyOfficeProperties properties;
    private final Semaphore processing = new Semaphore(1);

    PdfAnnotationCopies(LocalDocumentStore documents, ReportDocumentAccess reports, OnlyOfficeProperties properties) {
        this.documents = documents;
        this.reports = reports;
        this.properties = properties;
    }

    LocalDocumentStore.Document save(String sourceId, String operation, String name, MultipartFile submitted) throws IOException {
        requireSource(sourceId);
        if (!LocalDocumentStore.validId(operation)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "批注保存标识无效");
        }
        String resultName = BlankOfficeFiles.fileName(name, DocumentFormat.PDF);
        checkSize(submitted.getSize());
        if (!processing.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "正在保存另一份批注副本，请稍后重试");
        }
        try {
            return stage(sourceId, operation, resultName, submitted);
        } finally {
            processing.release();
        }
    }

    private void requireSource(String id) throws IOException {
        LocalDocumentStore.Document file = documents.require(id);
        SessionIdentity.requireRead(reports, id, file.isInternal());
        if (file.isInternal() || reports.isManagedDocument(id)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "批注副本仅用于普通文件库");
        }
        if (file.format() != DocumentFormat.PDF) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "请选择普通 PDF 文件");
        }
    }

    private LocalDocumentStore.Document stage(String id, String operation, String name, MultipartFile submitted) throws IOException {
        Path candidate = Files.createTempFile("office-pdf-annotation-", ".pdf");
        try {
            submitted.transferTo(candidate);
            long length = Files.size(candidate);
            checkSize(length);
            if (length != submitted.getSize()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "收到的批注副本不完整");
            }
            String owner = SessionIdentity.username();
            String key = "annotated-pdf\n" + owner + '\n' + id + '\n' + operation + '\n' + name + '\n' + DocumentDigest.sha256(candidate);
            String resultId = UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)).toString();
            LocalDocumentStore.Document existing = documents.findConversionResult(resultId);
            return existing == null ? publish(id, candidate, name, resultId) : existing;
        } finally {
            Files.deleteIfExists(candidate);
        }
    }

    private LocalDocumentStore.Document publish(String id, Path candidate, String name, String resultId) throws IOException {
        Path completed = Files.createTempFile("office-pdf-marked-", ".pdf");
        try {
            boolean changed;
            try (PDDocument pdf = open(candidate)) {
                validate(pdf);
                changed = new PdfAnnotationAppearance(properties.getStorageDirectory()).addMissing(pdf);
                if (changed) {
                    pdf.save(completed.toFile());
                }
            }
            Path artifact = changed ? completed : candidate;
            checkSize(Files.size(artifact));
            synchronized (reports.writeLock()) {
                requireSource(id);
                return documents.publishConvertedCopy(artifact, name, DocumentFormat.PDF, resultId);
            }
        } finally {
            Files.deleteIfExists(completed);
        }
    }

    private static PDDocument open(Path candidate) {
        try {
            return Loader.loadPDF(candidate.toFile(), IOUtils.createTempFileOnlyStreamCache());
        } catch (InvalidPasswordException failure) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "加密 PDF 无法保存批注副本", failure);
        } catch (IOException failure) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "无法读取批注后的 PDF", failure);
        }
    }

    private static void validate(PDDocument pdf) throws IOException {
        if (pdf.isEncrypted() || !pdf.getSignatureDictionaries().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "加密或已签名的 PDF 无法保存批注副本");
        }
        if (pdf.getNumberOfPages() < 1 || pdf.getNumberOfPages() > MAX_PAGES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "PDF 批注支持 1 至 300 页");
        }
    }

    private void checkSize(long size) {
        if (size <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "批注副本为空");
        }
        if (size > Math.min(properties.maxFileSizeBytes(), MAX_BYTES)) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "批注副本超过大小限制");
        }
    }
}
