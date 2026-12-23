package com.onlyoffice.pdf.copy;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.onlyoffice.config.OnlyOfficeProperties;
import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.report.ReportDocumentAccess;
import com.onlyoffice.security.SessionIdentity;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.UUID;

/** 为普通 PDF 下载副本统一校验权限、版本及暂存文件生命周期。@author WangYunL */
@Service
public final class PdfCopyService {
    private static final Logger LOG = LoggerFactory.getLogger(PdfCopyService.class);
    private static final int FILE_NAME_CODE_POINTS = 60;
    private static final String PDF_SUFFIX = ".pdf";
    private final LocalDocumentStore documents;
    private final ReportDocumentAccess reports;
    private final OnlyOfficeProperties properties;

    PdfCopyService(LocalDocumentStore documents, ReportDocumentAccess reports, OnlyOfficeProperties properties) {
        this.documents = documents;
        this.reports = reports;
        this.properties = properties;
    }

    public static Instant sourceVersion(String value) {
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException failure) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "来源文件版本无效，请刷新文件库");
        }
    }

    public Download create(String id, Instant updatedAt, String suffix, Rewrite rewrite) throws IOException {
        return createFromSnapshot(id, updatedAt, suffix, (snapshot, pdf, target) -> rewrite.apply(pdf, target));
    }

    /** 对需要比较原始字节的副本操作，交付同一份已验证的只读快照。@author WangYunL */
    public Download createFromSnapshot(String id, Instant updatedAt, String suffix, SnapshotRewrite rewrite) throws IOException {
        return withSnapshot(id, updatedAt, (snapshot, name) -> write(snapshot, outputName(name, suffix), rewrite));
    }

    /** 在相同权限与版本约束下读取可生成副本的 PDF，无需预先生成输出文件。@author WangYunL */
    public <T> T inspect(String id, Instant updatedAt, Inspect<T> inspect) throws IOException {
        return withSnapshot(id, updatedAt, (snapshot, name) -> withPdf(snapshot, inspect));
    }

    private <T> T withSnapshot(String id, Instant updatedAt, SnapshotWork<T> work) throws IOException {
        LocalDocumentStore.Document source = documents.require(id);
        SessionIdentity.requireRead(reports, id, source.isInternal());
        if (source.isInternal() || reports.isManagedDocument(id)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "报告文件请使用原有报告流程");
        }
        if (source.format() != DocumentFormat.PDF) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "此操作仅支持 PDF");
        }
        verifyVersion(source, updatedAt);
        checkSize(source.getSize());
        Path snapshot = documents.snapshot(source, key());
        try {
            verifyVersion(documents.require(id), updatedAt);
            checkSize(Files.size(snapshot));
            return work.apply(snapshot, source.getName());
        } finally {
            remove(snapshot);
        }
    }

    private Download write(Path snapshot, String name, SnapshotRewrite rewrite) throws IOException {
        Path target = Files.createFile(snapshot.resolveSibling(key() + ".snapshot"));
        boolean ready = false;
        try {
            withPdf(snapshot, pdf -> {
                rewrite.apply(snapshot, pdf, target);
                return null;
            });
            checkSize(Files.size(target));
            Download result = new Download(target, name);
            ready = true;
            return result;
        } finally {
            if (!ready) {
                remove(target);
            }
        }
    }

    private <T> T withPdf(Path snapshot, Inspect<T> inspect) {
        try (PDDocument pdf = Loader.loadPDF(snapshot.toFile(), IOUtils.createTempFileOnlyStreamCache())) {
            if (pdf.isEncrypted()) {
                throw alreadyProtected();
            }
            if (!pdf.getSignatureDictionaries().isEmpty()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "此 PDF 含数字签名，请使用已签名的原件");
            }
            return inspect.apply(pdf);
        } catch (InvalidPasswordException failure) {
            throw alreadyProtected();
        } catch (IOException failure) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "暂无法生成 PDF 副本，请检查来源文件");
        }
    }

    private void checkSize(long bytes) {
        if (bytes > properties.maxFileSizeBytes()) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "PDF 超过文件库大小上限");
        }
    }

    private void verifyVersion(LocalDocumentStore.Document file, Instant updatedAt) {
        if (!file.getUpdatedAt().equals(updatedAt)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "来源 PDF 已更新，请刷新后重试");
        }
    }

    private ResponseStatusException alreadyProtected() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "来源 PDF 已有加密保护，可下载原文件");
    }

    private String outputName(String name, String suffix) {
        String base = name.substring(0, name.length() - PDF_SUFFIX.length());
        if (base.codePointCount(0, base.length()) > FILE_NAME_CODE_POINTS) {
            base = base.substring(0, base.offsetByCodePoints(0, FILE_NAME_CODE_POINTS));
        }
        return base + suffix + PDF_SUFFIX;
    }

    private static String key() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private static void remove(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException failure) {
            LOG.warn("PDF 副本暂存文件未能立即删除");
        }
    }

    /** 接收已验证的源文档，将所需改动另存到暂存路径。@author WangYunL */
    public interface Rewrite {
        /**
         * 将改动后的 PDF 写入临时目标。
         *
         * @param pdf 已授权的源 PDF
         * @param target 暂存文件
         * @throws IOException PDF 读写失败时抛出
         * @author WangYunL
         */
        void apply(PDDocument pdf, Path target) throws IOException;
    }

    /** 同时提供来源字节和已载入的 PDF，将结果写入独立目标。@author WangYunL */
    public interface SnapshotRewrite {
        /**
         * 从同一份授权快照生成 PDF 结果。
         *
         * @param snapshot 来源快照路径
         * @param pdf 已载入的来源 PDF
         * @param target 暂存目标路径
         * @throws IOException 来源或目标无法读写时抛出
         * @author WangYunL
         */
        void apply(Path snapshot, PDDocument pdf, Path target) throws IOException;
    }

    /** 在来源 PDF 打开期间完成检查或副本写出。@author WangYunL */
    @FunctionalInterface
    public interface Inspect<T> {
        /**
         * 处理当前加载的 PDF。
         * @param pdf 已授权并核对版本的来源
         * @return 检查或写出结果
         * @throws IOException PDF 部件读写失败
         */
        T apply(PDDocument pdf) throws IOException;
    }

    /** 限定工作只能访问同一版本的暂存来源。@author WangYunL */
    @FunctionalInterface
    private interface SnapshotWork<T> {
        /**
         * 使用已核对的来源完成当前操作。
         * @param snapshot 来源的快照路径
         * @param name 来源文件名
         * @return 操作结果
         * @throws IOException 暂存文件读写失败
         */
        T apply(Path snapshot, String name) throws IOException;
    }

    /** 响应完成后回收临时附件，源文件仍由文件库管理。@author WangYunL */
    public static final class Download implements AutoCloseable {
        /** 供下载的 PDF 临时文件，仅供内部处理，不写入 JSON。@author WangYunL 2026-12-23 */
        @JsonIgnore
        public final Path file;
        @JsonIgnore
        public final String name;

        public Download(Path file, String name) {
            this.file = file;
            this.name = name;
        }

        @Override
        public void close() {
            remove(file);
        }
    }
}
