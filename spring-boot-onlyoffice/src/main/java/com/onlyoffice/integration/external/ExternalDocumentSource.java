package com.onlyoffice.integration.external;

import com.onlyoffice.document.storage.DocumentFormat;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.UUID;

/** 解析管理员外链文档请求，将可用的源文件交给编辑会话。@author WangYunL */
@Service
public class ExternalDocumentSource {
    private static final int MAX_NAME_LENGTH = 200;
    private static final int MAX_RESOURCE_ID_LENGTH = 200;
    private static final String EDIT_MODE = "edit";
    private static final String NEW_VERSION_MODE = "newVersion";

    private final ExternalUrlPolicy urlPolicy;
    private final ExternalDocumentDownloader downloader;

    ExternalDocumentSource(ExternalUrlPolicy urlPolicy, ExternalDocumentDownloader downloader) {
        this.urlPolicy = urlPolicy;
        this.downloader = downloader;
    }

    /** 编辑与新版本须显式指定资源标识，查看可从源地址生成标识。@author WangYunL */
    public Source resolve(String url, String externalResourceId, String fileType, String title, String mode, String saveMode) {
        String admin = requireAdministrator();
        String resourceId = trim(externalResourceId);
        boolean edit = EDIT_MODE.equals(mode);
        boolean resourceIdRequired = edit || NEW_VERSION_MODE.equals(saveMode);
        if (resourceId.isEmpty() && resourceIdRequired) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "外链编辑或另存版本必须提供 externalResourceId");
        }
        if (resourceId.length() > MAX_RESOURCE_ID_LENGTH || resourceId.codePoints().anyMatch(Character::isISOControl)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "externalResourceId 过长或包含控制字符");
        }
        URI address = urlPolicy.validate(parse(url));
        DocumentFormat format = resolveFormat(address, fileType);
        if (format.imagePreview()) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "图片请上传到文件库后快速预览");
        }
        if (edit && !format.editable()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "该外部文档格式仅支持查看");
        }
        String stableId = resourceId.isEmpty() ? "url\u0000" + address.toASCIIString() : "id\u0000" + resourceId;
        return new Source(address, fileName(title, format), format, resourceKey(admin, stableId));
    }

    /** 取件时再次验证实际解析地址，外端变更只会影响尚未创建的快照。@author WangYunL */
    public <T> T download(Source source, Receiver<T> receiver) throws IOException {
        return downloader.download(source.url, receiver::receive);
    }

    private static String requireAdministrator() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated() || authentication.getAuthorities().stream()
            .noneMatch(authority -> "ROLE_ADMIN".equals(authority.getAuthority()))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "只有管理员可以使用外部链接");
        }
        return authentication.getName();
    }

    private static URI parse(String url) {
        try {
            return URI.create(trim(url));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "外部 URL 格式无效");
        }
    }

    private static DocumentFormat resolveFormat(URI address, String fileType) {
        String extension = trim(fileType).toLowerCase(Locale.ROOT);
        if (!extension.isEmpty()) {
            return DocumentFormat.fromName("document" + (extension.startsWith(".") ? extension : "." + extension));
        }
        String path = address.getPath();
        return DocumentFormat.fromName(path.substring(path.lastIndexOf('/') + 1));
    }

    private static String fileName(String title, DocumentFormat format) {
        String name = trim(title).replaceAll("[\\p{Cntrl}/\\\\]", " ").trim();
        if (name.isEmpty()) {
            name = "document";
        }
        String suffix = "." + format.extension();
        if (name.toLowerCase(Locale.ROOT).endsWith(suffix)) {
            name = name.substring(0, name.length() - suffix.length());
            if (name.isEmpty()) {
                name = "document";
            }
        }
        int maxStemLength = MAX_NAME_LENGTH - suffix.length();
        if (name.length() > maxStemLength) {
            if (Character.isHighSurrogate(name.charAt(maxStemLength - 1))) {
                maxStemLength--;
            }
            name = name.substring(0, maxStemLength);
        }
        return name + suffix;
    }

    private static String resourceKey(String admin, String stableId) {
        // 使用独立的来源命名空间和登录主体，URL 摘要与业务 ID 也分别计算。@author WangYunL
        String material = "onlyoffice:external:v1\u0000" + admin.length() + ':' + admin + '\u0000' + stableId;
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(material.getBytes(StandardCharsets.UTF_8));
            ByteBuffer bits = ByteBuffer.wrap(digest);
            long high = (bits.getLong() & 0xffffffffffff0fffL) | 0x0000000000008000L;
            long low = (bits.getLong() & 0x3fffffffffffffffL) | 0x8000000000000000L;
            return new UUID(high, low).toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("当前 Java 运行环境缺少 SHA-256", e);
        }
    }

    private static String trim(String value) {
        return value == null ? "" : value.trim();
    }

    /** 外链取件和存储之间的流消费接口。@author WangYunL */
    @FunctionalInterface
    public interface Receiver<T> {
        /**
         * 在响应仍可读时完整消费文件流。
         *
         * @param input 外部文件流
         * @return 文件落盘或预览准备结果
         * @throws IOException 文件交接失败
         * @author WangYunL
         */
        T receive(InputStream input) throws IOException;
    }

    /** 已授权的外部源描述，其原始 URL 仅在服务端取件时使用。@author WangYunL */
    public static final class Source {
        private final URI url;
        private final String name;
        private final DocumentFormat format;
        private final String resourceKey;

        private Source(URI url, String name, DocumentFormat format, String resourceKey) {
            this.url = url;
            this.name = name;
            this.format = format;
            this.resourceKey = resourceKey;
        }

    public     String getName() {
            return name;
        }

    public     DocumentFormat getFormat() {
            return format;
        }

    public     String getResourceKey() {
            return resourceKey;
        }
    }
}
