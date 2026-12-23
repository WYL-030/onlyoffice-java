package com.onlyoffice.word.review;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.conversion.ConversionSourceStore;
import com.onlyoffice.document.storage.DocumentDigest;
import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.integration.documentserver.DocumentServerClient;

import org.springframework.core.io.ClassPathResource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Semaphore;
import java.util.regex.Pattern;
import javax.servlet.http.HttpServletResponse;

/** 在冻结副本上调用原生修订处理，并校验清稿后再下载。@author WangYunL */
@Service
public class WordReviewCleanService {
    private static final long MAX_SOURCE_BYTES = 32L * 1024 * 1024;
    private static final Pattern REVISION = Pattern.compile("[0-9a-f]{64}");
    private final ClassPathResource script = new ClassPathResource("onlyoffice-builder/review-clean.js");
    private final ConversionSourceStore sources;
    private final DocumentServerClient documentServer;
    private final Semaphore processing = new Semaphore(1);

    WordReviewCleanService(ConversionSourceStore sources, DocumentServerClient documentServer) {
        this.sources = sources;
        this.documentServer = documentServer;
    }

    WordReviewSummary inspect(LocalDocumentStore.Document file) throws IOException {
        try (ConversionSourceStore.Source source = sources.registerDocument(file)) {
            return examine(source);
        }
    }

    void download(LocalDocumentStore.Document file, JsonNode request, HttpServletResponse response) throws IOException {
        String revision = request.path("revision").asText();
        if (!REVISION.matcher(revision).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请先检查 DOCX，再生成清稿");
        }
        WordReviewCleanOptions options = WordReviewCleanOptions.read(request);
        withCleanSlot(() -> {
            try (ConversionSourceStore.Source source = sources.registerDocument(file)) {
                WordReviewSummary before = examine(source);
                if (!revision.equals(before.revision)) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "Word 文件已变更，请重新检查后生成清稿");
                }
                writeCleanCopy(source, before, options, "-清稿.docx", response);
            }
        });
    }

    /** 已核验的比较产物转换为临时签名源，后续与单文件清稿共用写入和校验。@author WangYunL */
    public void downloadCompared(Path revisions, String name, WordReviewCleanOptions options, HttpServletResponse response) throws IOException {
        WordReviewSummary before = reviewPackage(revisions);
        try (InputStream input = Files.newInputStream(revisions);
             ConversionSourceStore.Source source = sources.registerPreview(name, input)) {
            writeCleanCopy(source, before, options, "-对照清稿.docx", response);
        }
    }

    /** 比较和单文件清稿共用同一并发预算。@author WangYunL */
    public void withCleanSlot(CleanDelivery delivery) throws IOException {
        if (!processing.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "已有清稿正在生成，请稍后重试");
        }
        try {
            delivery.write();
        } finally {
            processing.release();
        }
    }

    private void writeCleanCopy(ConversionSourceStore.Source source, WordReviewSummary before,
                                WordReviewCleanOptions options, String suffix, HttpServletResponse response) throws IOException {
        String name = source.name.substring(0, source.name.lastIndexOf('.')) + suffix;
        boolean removeExistingComments = options.removeComments && before.hasComments();
        if (!before.hasRevisions() && !before.tracking && !removeExistingComments) {
            send(source.path, name, response);
            return;
        }
        requireUnprotected(before);
        Path output = sources.createComparisonFile();
        try {
            generate(source, options, output);
            send(output, name, response);
        } finally {
            sources.removeFile(output);
        }
    }

    public static void requireCleanSource(Path source) throws IOException {
        requireUnprotected(reviewPackage(source));
    }

    private static void requireUnprotected(WordReviewSummary summary) {
        if (summary.protectedReview) {
            throw new ResponseStatusException(HttpStatus.LOCKED, "文档启用了编辑限制，请先在 Word 中核对保护设置");
        }
    }

    private static WordReviewSummary examine(ConversionSourceStore.Source source) throws IOException {
        WordReviewSummary summary = reviewPackage(source.path);
        summary.revision = DocumentDigest.sha256(source.name + '\n' + DocumentDigest.sha256(source.path));
        return summary;
    }

    private static WordReviewSummary reviewPackage(Path source) throws IOException {
        if (Files.size(source) > MAX_SOURCE_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "单份 DOCX 清稿最多支持 32 MiB");
        }
        try {
            return WordReviewPackage.inspect(source);
        } catch (IOException failure) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "无法检查 DOCX 的审阅标记，请核对文件格式及完整性");
        }
    }

    private void generate(ConversionSourceStore.Source source, WordReviewCleanOptions options, Path output) {
        // 首行原生指令兼容文档服务 8.3，URL 仅由本服务签发。@author WangYunL
        String url = URI.create(sources.sourceUrl(source)).toASCIIString();
        byte[] prefix = ("builder.OpenFile(\"" + url + "\");\n").getBytes(StandardCharsets.UTF_8);
        try (InputStream instructions = new SequenceInputStream(new ByteArrayInputStream(prefix), script.getInputStream());
             ConversionSourceStore.Source builder = sources.registerComparisonScript(instructions)) {
            String result = documentServer.cleanReviewedDocument(sources.sourceUrl(builder), options.accept, options.removeComments);
            documentServer.download(result, (input, size) -> sources.copyLimited(input, output, size));
            WordReviewSummary after = WordReviewPackage.inspect(output);
            boolean unprocessedComments = options.removeComments && after.hasComments();
            if (after.hasRevisions() || after.tracking || unprocessedComments) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "文档服务产物仍含须处理的审阅标记，未生成可下载的清稿");
            }
        } catch (IOException | IllegalArgumentException failure) {
            // 异常上下文可能含临时签名，不把原消息返回给浏览器。@author WangYunL
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "文档服务未能生成并验证 Word 清稿");
        }
    }

    private static void send(Path path, String name, HttpServletResponse response) throws IOException {
        response.setContentType(DocumentFormat.DOCX.mediaType());
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
            .filename(name, StandardCharsets.UTF_8).build().toString());
        response.setHeader(HttpHeaders.CACHE_CONTROL, CacheControl.noStore().getHeaderValue());
        response.setContentLengthLong(Files.size(path));
        Files.copy(path, response.getOutputStream());
    }

    /** 在清稿资源配额内完成生成和下载。@author WangYunL */
    @FunctionalInterface
    public interface CleanDelivery {
        /**
         * 写入已经核验的附件。
         *
         * @throws IOException 无法读取或写入下载文件
         * @author WangYunL
         */
        void write() throws IOException;
    }
}
