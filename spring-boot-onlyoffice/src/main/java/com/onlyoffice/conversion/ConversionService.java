package com.onlyoffice.conversion;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.integration.documentserver.DocumentServerClient;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * 复用原系统的正式文档转 PDF 和临时 DOCX 转 PDF 流程。
 *
 * @author WangYunL
 */
@Service
public class ConversionService {
    private static final Logger LOG = LoggerFactory.getLogger(ConversionService.class);
    private static final byte[] PDF_MAGIC = "%PDF-".getBytes(StandardCharsets.US_ASCII);
    private static final String PDF_SUFFIX = ".pdf";
    private static final int MAX_TITLE_CODE_POINTS = 120;

    private final LocalDocumentStore documentStore;
    private final ConversionSourceStore sourceStore;
    private final DocumentServerClient documentServer;

    ConversionService(LocalDocumentStore documentStore, ConversionSourceStore sourceStore,
                      DocumentServerClient documentServer) {
        this.documentStore = documentStore;
        this.sourceStore = sourceStore;
        this.documentServer = documentServer;
    }

    public Result documentToPdf(String id, String title) throws IOException {
        return documentToPdf(documentStore.require(id), title);
    }

    Result documentToPdf(LocalDocumentStore.Document document, String title) throws IOException {
        if (document.format().imagePreview()) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "图片请使用文件库的快速预览");
        }
        try (ConversionSourceStore.Source source = sourceStore.registerDocument(document)) {
            return convert(source, pdfName(title, document.getName()));
        }
    }

    /** 从已存文件生成带有水印的独立 PDF。@author WangYunL */
    public Result documentToSharedPdf(LocalDocumentStore.Document document, JsonNode watermark) throws IOException {
        if (!document.isEditable() || watermark == null || !watermark.isObject()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "分享需要可编辑的 Office 源文件和水印");
        }
        try (ConversionSourceStore.Source source = sourceStore.registerDocument(document)) {
            return convert(source, pdfName(null, document.getName()), watermark);
        }
    }

    public Result previewDocxToPdf(String name, InputStream input, String title) throws IOException {
        if (name == null || DocumentFormat.fromName(name) != DocumentFormat.DOCX) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "临时预览仅支持 DOCX");
        }
        try (ConversionSourceStore.Source source = sourceStore.registerPreview(name, input)) {
            return convert(source, pdfName(title, name));
        }
    }

    /** 使用 XLSX 快照原有打印设置生成 PDF，不覆盖纸型、方向和打印区域。@author WangYunL */
    public Result workbookPrintPdf(String name, String title, InputStream input) throws IOException {
        try (ConversionSourceStore.Source source = sourceStore.registerWorkbookPrint(name, input)) {
            return convert(source, pdfName(title, name));
        }
    }

    /** 将同一次比较检查过的 PPTX 来源转为静态页面。@author WangYunL */
    public Result presentationComparisonPdf(ConversionSourceStore.Source source) {
        return convert(source, pdfName(null, source.name));
    }

    /** 返回经过头标识检查的 PDF，失败和响应结束时均清理暂存产物。@author WangYunL */
    private Result convert(ConversionSourceStore.Source source, String name) {
        return convert(source, name, null);
    }

    private Result convert(ConversionSourceStore.Source source, String name, JsonNode watermark) {
        Path output = sourceStore.createResultFile();
        boolean completed = false;
        try {
            if (source.format == DocumentFormat.PDF) {
                try (InputStream input = Files.newInputStream(source.path)) {
                    sourceStore.copyLimited(input, output, Files.size(source.path));
                }
            } else {
                String pdfUrl = documentServer.convert(source.key, sourceStore.sourceUrl(source),
                    source.format, DocumentFormat.PDF, name, watermark);
                documentServer.download(pdfUrl, (input, size) -> sourceStore.copyLimited(input, output, size));
            }
            validatePdf(output);
            completed = true;
            return new Result(name, output);
        } catch (IOException | IllegalArgumentException e) {
            // 服务端转换或签名下载的异常可能包含地址，只将异常类型写入日志。@author WangYunL
            LOG.warn("文档转换 PDF 失败，文件类型={}，异常类型={}", source.format.extension(),
                e.getClass().getSimpleName());
            if (source.format == DocumentFormat.PDF) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "该文件不是有效的 PDF 文档");
            }
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "文档服务未能生成有效的 PDF", e);
        } finally {
            if (!completed) {
                sourceStore.removeFile(output);
            }
        }
    }

    private void validatePdf(Path output) throws IOException {
        try (InputStream input = Files.newInputStream(output)) {
            for (byte pdfByte : PDF_MAGIC) {
                if (input.read() != pdfByte) {
                    throw new IOException("PDF 内容头标识无效");
                }
            }
        }
    }

    private String pdfName(String title, String originalName) {
        String name = title == null || title.trim().isEmpty()
            ? originalName.substring(0, originalName.lastIndexOf('.')) : title.trim();
        String safeName = name.replaceAll("[\\\\/\\p{Cntrl}]", "_").trim();
        if (safeName.toLowerCase(Locale.ROOT).endsWith(PDF_SUFFIX)) {
            safeName = safeName.substring(0, safeName.length() - PDF_SUFFIX.length()).trim();
        }
        int codePoints = safeName.codePointCount(0, safeName.length());
        if (codePoints > MAX_TITLE_CODE_POINTS) {
            safeName = safeName.substring(0, safeName.offsetByCodePoints(0, MAX_TITLE_CODE_POINTS)).trim();
        }
        return (safeName.isEmpty() ? "document" : safeName) + PDF_SUFFIX;
    }

    /** 控制层完成文件输出后负责释放临时 PDF。@author WangYunL */
    public final class Result implements AutoCloseable {
        final String name;
        /** 转换结果的临时文件路径，仅供内部处理，不写入 JSON。@author WangYunL 2026-12-23 */
        @JsonIgnore
        public final Path path;

        private Result(String name, Path path) {
            this.name = name;
            this.path = path;
        }

        /** 报告流程可在结果释放前读取 PDF 数据。@author WangYunL */
        public byte[] readBytes() throws IOException {
            return Files.readAllBytes(path);
        }

        /** 打印预览按已生成的文件流式输出，避免将双侧结果同时装入后端内存。@author WangYunL */
        public long size() throws IOException {
            return Files.size(path);
        }

        public void copyTo(OutputStream output) throws IOException {
            Files.copy(path, output);
        }

        /** 下游排版可直接读取临时 PDF，先关闭 PDF 文档再释放转换结果。@author WangYunL */
        public PDDocument openPdf() throws IOException {
            return Loader.loadPDF(path.toFile(), IOUtils.createTempFileOnlyStreamCache());
        }

        /** 将已经校验的 PDF 交给分享归档，返回前在同一数据目录内原子移动。@author WangYunL */
        public void moveTo(Path target) throws IOException {
            Files.move(path, target, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        }

        @Override
        public void close() {
            sourceStore.removeFile(path);
        }
    }
}
