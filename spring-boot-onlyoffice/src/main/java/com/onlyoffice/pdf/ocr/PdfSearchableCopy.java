package com.onlyoffice.pdf.ocr;

import com.fasterxml.jackson.databind.JsonNode;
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
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.Semaphore;

/** 按已读取的 PDF 快照生成独立可搜索副本，复用文件库校验与原子发布。@author WangYunL */
@Service
class PdfSearchableCopy {
    private static final long MAX_SOURCE = 48L * 1024 * 1024;
    private static final long MAX_OUTPUT = 64L * 1024 * 1024;
    private static final int MAX_PAGES = 300;
    private final Semaphore processing = new Semaphore(1);
    private final LocalDocumentStore documents;
    private final ReportDocumentAccess reports;

    PdfSearchableCopy(LocalDocumentStore documents, ReportDocumentAccess reports) {
        this.documents = documents;
        this.reports = reports;
    }

    /** 快照本身与下发的摘要一致，之后替换源文件时会明确要求重新读取。@author WangYunL */
    Path snapshot(String id) throws IOException {
        LocalDocumentStore.Document source = documents.require(id);
        SessionIdentity.requireRead(reports, id, source.isInternal());
        if (source.isInternal() || reports.isManagedDocument(id)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "生成可搜索副本仅用于普通文件库");
        }
        if (source.format() != DocumentFormat.PDF) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "请选择需要识别文字层的 PDF 文件");
        }
        Path snapshot = documents.snapshot(source, UUID.randomUUID().toString().replace("-", ""));
        boolean ready = false;
        try {
            if (Files.size(snapshot) > MAX_SOURCE) {
                throw limit("源 PDF 超过 48 MiB");
            }
            ready = true;
            return snapshot;
        } finally {
            if (!ready) {
                Files.deleteIfExists(snapshot);
            }
        }
    }

    LocalDocumentStore.Document create(String id, JsonNode request) throws IOException {
        PdfOcrPlan plan = PdfOcrPlan.read(request);
        if (!processing.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "正在生成另一份可搜索 PDF，请稍后重试");
        }
        try {
            return createFromSnapshot(id, plan, request);
        } finally {
            processing.release();
        }
    }

    private LocalDocumentStore.Document createFromSnapshot(String id, PdfOcrPlan plan, JsonNode request) throws IOException {
        Path source = snapshot(id);
        try {
            String key = "searchable-pdf\n" + SessionIdentity.username() + '\n' + id + '\n' + plan.operation + '\n' + DocumentDigest.sha256(request.toString());
            String resultId = UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)).toString();
            LocalDocumentStore.Document existing = documents.findConversionResult(resultId);
            if (existing != null) {
                return existing;
            }
            if (!plan.digest.equals(DocumentDigest.sha256(source))) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "源 PDF 已更新，请重新读取和识别");
            }
            return publish(source, plan, resultId);
        } finally {
            Files.deleteIfExists(source);
        }
    }

    private LocalDocumentStore.Document publish(Path source, PdfOcrPlan plan, String resultId) throws IOException {
        Path result = Files.createTempFile("office-searchable-pdf-", ".pdf");
        try {
            try (PDDocument pdf = open(source)) {
                validate(pdf);
                PdfOcrTextLayer.write(pdf, plan);
                pdf.save(result.toFile());
            }
            if (Files.size(result) > MAX_OUTPUT) {
                throw limit("生成的 PDF 超过 64 MiB");
            }
            return documents.publishConvertedCopy(result, plan.name, DocumentFormat.PDF, resultId);
        } finally {
            Files.deleteIfExists(result);
        }
    }

    private static PDDocument open(Path source) {
        try {
            return Loader.loadPDF(source.toFile(), IOUtils.createTempFileOnlyStreamCache());
        } catch (InvalidPasswordException failure) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "源 PDF 受密码保护", failure);
        } catch (IOException failure) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "无法读取源 PDF", failure);
        }
    }

    private static void validate(PDDocument pdf) throws IOException {
        if (pdf.isEncrypted() || !pdf.getSignatureDictionaries().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "加密或已签名的 PDF 无法生成文字层副本");
        }
        if (pdf.getNumberOfPages() > MAX_PAGES) {
            throw limit("源 PDF 不能超过 300 页");
        }
    }

    private static ResponseStatusException limit(String reason) {
        return new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, reason);
    }
}
