package com.onlyoffice.word.comparison;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.config.OnlyOfficeProperties;
import com.onlyoffice.conversion.ConversionSourceStore;
import com.onlyoffice.document.comparison.ComparisonDocxPackage;
import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.integration.documentserver.DocumentServerClient;
import com.onlyoffice.word.review.WordReviewCleanOptions;
import com.onlyoffice.word.review.WordReviewCleanService;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
import java.util.Map;
import javax.servlet.http.HttpServletResponse;

/** 使用 ONLYOFFICE 生成带修订的比较稿，负责源快照、产物验证和响应后的暂存清理。@author WangYunL */
@Service
public class ComparisonExportService {
    private static final Logger LOG = LoggerFactory.getLogger(ComparisonExportService.class);
    private final ConversionSourceStore sources;
    private final DocumentServerClient documentServer;
    private final WordReviewCleanService cleaner;
    private final ClassPathResource comparisonScript = new ClassPathResource("onlyoffice-builder/compare.js");

    ComparisonExportService(ConversionSourceStore sources, DocumentServerClient documentServer, WordReviewCleanService cleaner) {
        this.sources = sources;
        this.documentServer = documentServer;
        this.cleaner = cleaner;
    }

    /** 两侧源快照都须符合清稿的格式、大小和编辑限制规则。@author WangYunL */
    public void requireCleanSources(Path original, Path revised) throws IOException {
        WordReviewCleanService.requireCleanSource(original);
        WordReviewCleanService.requireCleanSource(revised);
    }

    /** 把同一套原生比较生成的中间修订稿交给清稿流程，中间稿随本次下载释放。@author WangYunL */
    public void writeCleanComparison(String originalUrl, String revisedUrl, String name, JsonNode request,
                                     HttpServletResponse response) throws IOException {
        WordReviewCleanOptions options = WordReviewCleanOptions.read(request);
        cleaner.withCleanSlot(() -> withComparison(originalUrl, revisedUrl, output -> {
            cleaner.downloadCompared(output, name, options, response);
            return null;
        }));
    }

    /** 从文件库直接下载时，各复制一份稳定快照供文档服务取件。@author WangYunL */
    public void writeComparison(LocalDocumentStore.Document original, LocalDocumentStore.Document revised,
                                HttpServletResponse response) throws IOException {
        try (ConversionSourceStore.Source originalSource = sources.registerDocument(original);
             ConversionSourceStore.Source revisedSource = sources.registerDocument(revised)) {
            ComparisonDocxPackage.requireSource(originalSource.path);
            ComparisonDocxPackage.requireSource(revisedSource.path);
            writeComparison(sources.sourceUrl(originalSource), sources.sourceUrl(revisedSource),
                revised.getName(), response);
        }
    }

    /** 使用与双栏相同的修订稿生成流程，输出完成后统一清理临时文件。@author WangYunL */
    public void writeComparison(String originalSnapshotUrl, String revisedSnapshotUrl, String revisedName,
                                HttpServletResponse response) throws IOException {
        withComparison(originalSnapshotUrl, revisedSnapshotUrl, output -> {
            String name = revisedName.substring(0, revisedName.lastIndexOf('.')) + "-修订对比.docx";
            response.setContentType(DocumentFormat.DOCX.mediaType());
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                .filename(name, StandardCharsets.UTF_8).build().toString());
            response.setHeader(HttpHeaders.CACHE_CONTROL, CacheControl.noStore().getHeaderValue());
            response.setContentLengthLong(Files.size(output));
            Files.copy(output, response.getOutputStream());
            return null;
        });
    }

    /** 从同一对快照生成 Word 原生修订稿，再按原稿和新版投影为可对齐的行。@author WangYunL */
    public Map<String, Object> sideBySide(String originalUrl, String revisedUrl) throws IOException {
        return withComparison(originalUrl, revisedUrl, output -> {
            try {
                return ComparisonTextProjection.read(output);
            } catch (IOException e) {
                LOG.warn("无法读取双栏比较正文，异常类型={}", e.getClass().getSimpleName());
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "无法读取修订稿正文，请重试或查看原版修订");
            }
        });
    }

    /** 每次请求独占临时产物，生成、解析或写入响应失败时均可释放。@author WangYunL */
    private <T> T withComparison(String originalUrl, String revisedUrl, ResultReader<T> reader) throws IOException {
        Path output = sources.createComparisonFile();
        try {
            generate(originalUrl, revisedUrl, output);
            return reader.read(output);
        } finally {
            sources.removeFile(output);
        }
    }

    /** 在文件有效期内读取结果并交付给调用方。@author WangYunL */
    @FunctionalInterface
    private interface ResultReader<T> {
        /**
         * 读取已验证的 DOCX 文件。
         * @param output 本次比较生成的临时文件
         * @return 对应的读取结果
         * @throws IOException 读取文件或输出数据失败
         */
        T read(Path output) throws IOException;
    }

    private void generate(String originalUrl, String revisedUrl, Path target) {
        try (InputStream script = buildScript(originalUrl);
             ConversionSourceStore.Source scriptSource = sources.registerComparisonScript(script)) {
            String url = documentServer.compareDocuments(sources.sourceUrl(scriptSource), revisedUrl);
            documentServer.download(url, (input, size) -> sources.copyLimited(input, target, size));
            ComparisonDocxPackage.validate(target);
        } catch (IOException | IllegalArgumentException e) {
            // 异常消息可能含签名链接，仅输出异常类型。@author WangYunL
            LOG.warn("生成文档比较修订稿失败，异常类型={}", e.getClass().getSimpleName());
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                "文档服务未能生成有效的修订稿，请核对 DOCX、Document Builder 服务和取件地址");
        }
    }

    /** 8.3 的脚本解释器要求首条原生指令先打开原稿，之后才能读取 JS 参数。@author WangYunL */
    private InputStream buildScript(String originalUrl) throws IOException {
        URI address = URI.create(originalUrl);
        if (!OnlyOfficeProperties.isHttpAddress(address)) {
            throw new IllegalArgumentException("比较原稿取件地址无效");
        }
        // URI 拒绝裸引号、反斜线和控制符，非 ASCII 字符百分号编码后再作为单行字面量。@author WangYunL
        String firstLine = "builder.OpenFile(\"" + address.toASCIIString() + "\");\n";
        return new SequenceInputStream(new ByteArrayInputStream(firstLine.getBytes(StandardCharsets.UTF_8)),
            comparisonScript.getInputStream());
    }
}
