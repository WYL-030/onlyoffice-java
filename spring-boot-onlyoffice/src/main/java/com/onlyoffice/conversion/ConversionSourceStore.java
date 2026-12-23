package com.onlyoffice.conversion;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.onlyoffice.config.OnlyOfficeProperties;
import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.security.OnlyOfficeTokens;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 保存一次性转换源文件和签名，转换结束后注销并清理文件。
 *
 * @author WangYunL
 */
@Component
public class ConversionSourceStore {
    private static final Logger LOG = LoggerFactory.getLogger(ConversionSourceStore.class);
    private static final long SOURCE_TTL_MILLIS = 120000L;
    private static final int BUFFER_SIZE = 16384;

    private final Map<String, Source> activeSources = new ConcurrentHashMap<>();
    private final LocalDocumentStore documentStore;
    private final OnlyOfficeTokens tokens;
    private final Path temporaryDirectory;
    private final String callbackBase;
    private final long maxFileBytes;

    ConversionSourceStore(LocalDocumentStore documentStore, OnlyOfficeProperties properties,
                          OnlyOfficeTokens tokens) throws IOException {
        // 先由本地文件库获取独占锁，再清理上次进程遗留的转换文件。@author WangYunL
        this.documentStore = documentStore;
        this.tokens = tokens;
        this.callbackBase = OnlyOfficeProperties.base(properties.getCallbackBaseUrl());
        this.maxFileBytes = properties.maxFileSizeBytes();
        this.temporaryDirectory = Files.createDirectories(properties.getStorageDirectory().resolve("conversion"));
        clearPreviousFiles();
    }

    public Source registerDocument(LocalDocumentStore.Document document) throws IOException {
        String key = newKey();
        return register(key, document.getName(), document.format(), documentStore.snapshot(document, key));
    }

    /** 复制本次预览上传内容，避免临时文件进入正式文件库。@author WangYunL */
    public Source registerPreview(String name, InputStream input) throws IOException {
        return registerTemporary(name, DocumentFormat.DOCX, input);
    }

    /** 仅发布已经通过工作簿版本校验的打印快照。@author WangYunL */
    Source registerWorkbookPrint(String name, InputStream input) throws IOException {
        return registerTemporary(name, DocumentFormat.XLSX, input);
    }

    /** 幻灯片比较使用一次性签名来源，保持正式演示文稿不变。@author WangYunL */
    public Source registerPresentationPreview(String name, InputStream input) throws IOException {
        return registerTemporary(name, DocumentFormat.PPTX, input);
    }

    /** 生成器通过原有签名取件路由读取脚本，脚本随请求结束注销。@author WangYunL */
    public Source registerComparisonScript(InputStream script) throws IOException {
        return registerTemporary("comparison.docbuilder", DocumentFormat.TXT, script);
    }

    private Source registerTemporary(String name, DocumentFormat format, InputStream input) throws IOException {
        String key = newKey();
        Path target = temporaryDirectory.resolve("source-" + key + ".tmp");
        try {
            copyLimited(input, target, -1);
            return register(key, name, format, target);
        } catch (IOException | RuntimeException e) {
            removeFile(target);
            throw e;
        }
    }

    Source requireSource(String key, long expiresAt, String signature) {
        Source source = activeSources.get(key);
        if (source == null || source.expiresAt != expiresAt || !tokens.validDownload(key, expiresAt, signature)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "转换源下载签名无效或已过期");
        }
        return source;
    }

    public String sourceUrl(Source source) {
        return callbackBase + "/api/onlyoffice/conversion/source/" + source.key + "?expireAt=" + source.expiresAt
            + "&signature=" + tokens.downloadSignature(source.key, source.expiresAt);
    }

    public Path createResultFile() {
        return temporaryDirectory.resolve("result-" + newKey() + ".pdf");
    }

    /** 将比较修订稿与 PDF 暂存在同一受控目录。@author WangYunL */
    public Path createComparisonFile() {
        return temporaryDirectory.resolve("result-" + newKey() + ".docx");
    }

    /** 暂存仅供幻灯片比较渲染使用的展开版。@author WangYunL */
    public Path createPresentationFile() {
        return temporaryDirectory.resolve("result-" + newKey() + ".pptx");
    }

    /** 按上限流式复制，并检查服务端声明的长度，避免提供截断产物。@author WangYunL */
    public void copyLimited(InputStream input, Path target, long expectedBytes) throws IOException {
        long totalBytes = 0;
        byte[] buffer = new byte[BUFFER_SIZE];
        try (OutputStream output = Files.newOutputStream(target)) {
            int count;
            while ((count = input.read(buffer)) != -1) {
                totalBytes += count;
                if (totalBytes > maxFileBytes) {
                    throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "文件超过大小限制");
                }
                output.write(buffer, 0, count);
            }
        }
        if (totalBytes == 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "文件内容为空");
        }
        if (expectedBytes >= 0 && expectedBytes != totalBytes) {
            throw new IOException("转换产物下载长度不匹配");
        }
    }

    public void removeFile(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException e) {
            LOG.warn("转换暂存文件删除失败，应用重启时将再次清理");
        }
    }

    private Source register(String key, String name, DocumentFormat format, Path path) {
        Source source = new Source(key, name, format, path);
        activeSources.put(key, source);
        return source;
    }

    private void clearPreviousFiles() throws IOException {
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(temporaryDirectory)) {
            for (Path path : entries) {
                String name = path.getFileName().toString();
                if (name.matches("source-[0-9a-f]{32}\\.tmp|result-[0-9a-f]{32}\\.(?:pdf|docx|pptx)")
                    && Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                    Files.deleteIfExists(path);
                }
            }
        }
    }

    private String newKey() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    /** 临时转换的文件来源以及供文档服务拉取的有效期。@author WangYunL */
    public final class Source implements AutoCloseable {
        final String key;
        /** 转换源的文件名，仅供内部处理，不写入 JSON。@author WangYunL 2026-12-23 */
        @JsonIgnore
        public final String name;
        final DocumentFormat format;
        @JsonIgnore
        public final Path path;
        final long expiresAt = System.currentTimeMillis() + SOURCE_TTL_MILLIS;

        private Source(String key, String name, DocumentFormat format, Path path) {
            this.key = key;
            this.name = name;
            this.format = format;
            this.path = path;
        }

        @Override
        public void close() {
            activeSources.remove(key, this);
            removeFile(path);
        }
    }
}
