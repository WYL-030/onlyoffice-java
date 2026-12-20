package com.onlyoffice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import javax.annotation.PostConstruct;
import java.net.URI;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

/** Document Server 地址、签名与文件存储配置。@author WangYunL */
@ConfigurationProperties("onlyoffice")
public class OnlyOfficeProperties {
    private static final String HEADER_NAME_PATTERN = "[A-Za-z0-9-]+";
    private static final long MAX_SESSION_TTL_SECONDS = 2592000L;
    private static final int MIN_EXTERNAL_TIMEOUT_SECONDS = 1;
    private static final int MAX_EXTERNAL_TIMEOUT_SECONDS = 300;

    private URI documentServerUrl;
    private URI documentServerInternalUrl;
    private URI callbackBaseUrl;
    private String jwtSecret;
    private String jwtHeader = "Authorization";
    private Path storageDirectory = Paths.get("data");
    private int maxFileSizeMb = 100;
    private long sessionTtlSeconds = 86400;
    private int statusPollIntervalMillis = 2000;
    private List<URI> callbackAllowedOrigins = new ArrayList<>();
    private List<String> externalUrlAllowHosts = new ArrayList<>();
    private int externalDownloadConnectTimeoutSeconds = 10;
    private int externalDownloadReadTimeoutSeconds = 60;

    /** 启动时检查地址角色和必要参数，避免打开文档后才发现部署配置错误。@author WangYunL */
    @PostConstruct
    public void validate() {
        validateBase(documentServerUrl, "document-server-url");
        if (documentServerInternalUrl == null) {
            documentServerInternalUrl = documentServerUrl;
        }
        validateBase(documentServerInternalUrl, "document-server-internal-url");
        validateBase(callbackBaseUrl, "callback-base-url");
        for (URI origin : callbackAllowedOrigins) {
            validateBase(origin, "callback-allowed-origins");
            if (!origin.getPath().isEmpty() && !"/".equals(origin.getPath())) {
                throw new IllegalArgumentException("onlyoffice.callback-allowed-origins 只接受源地址");
            }
        }
        if (jwtSecret == null || jwtSecret.trim().isEmpty()) {
            throw new IllegalArgumentException("必须设置 onlyoffice.jwt-secret，并与 Document Server 保持一致");
        }
        if (jwtHeader == null || !jwtHeader.matches(HEADER_NAME_PATTERN)) {
            throw new IllegalArgumentException("onlyoffice.jwt-header 无效");
        }
        if (maxFileSizeMb <= 0 || sessionTtlSeconds <= 0 || sessionTtlSeconds > MAX_SESSION_TTL_SECONDS
            || statusPollIntervalMillis <= 0) {
            throw new IllegalArgumentException("OnlyOffice 的文件大小、会话期限或轮询间隔配置无效");
        }
        if (!validTimeout(externalDownloadConnectTimeoutSeconds) || !validTimeout(externalDownloadReadTimeoutSeconds)) {
            throw new IllegalArgumentException("OnlyOffice 外链下载超时应为 1 至 300 秒");
        }
    }

    /** 校验外链网络时限，避免传入持续等待或溢出的毫秒数。@author WangYunL */
    private static boolean validTimeout(int timeoutSeconds) {
        return timeoutSeconds >= MIN_EXTERNAL_TIMEOUT_SECONDS && timeoutSeconds <= MAX_EXTERNAL_TIMEOUT_SECONDS;
    }

    private static void validateBase(URI value, String key) {
        if (!isHttpAddress(value) || value.getRawQuery() != null) {
            throw new IllegalArgumentException("onlyoffice." + key + " 必须是有效的 HTTP 或 HTTPS 基址");
        }
    }

    public static boolean isHttpAddress(URI value) {
        return value != null && value.getHost() != null && value.getRawUserInfo() == null
            && value.getRawFragment() == null && value.getPort() <= 65535 && value.getPort() != 0
            && ("http".equalsIgnoreCase(value.getScheme()) || "https".equalsIgnoreCase(value.getScheme()));
    }

    public static String base(URI value) {
        return value.toASCIIString().replaceFirst("/+$", "");
    }

    public long maxFileSizeBytes() { return maxFileSizeMb * 1024L * 1024L; }

    public URI getDocumentServerUrl() { return documentServerUrl; }
    public void setDocumentServerUrl(URI value) { this.documentServerUrl = value; }
    public URI getDocumentServerInternalUrl() { return documentServerInternalUrl; }
    public void setDocumentServerInternalUrl(URI value) { this.documentServerInternalUrl = value; }
    public URI getCallbackBaseUrl() { return callbackBaseUrl; }
    public void setCallbackBaseUrl(URI value) { this.callbackBaseUrl = value; }
    public String getJwtSecret() { return jwtSecret; }
    public void setJwtSecret(String value) { this.jwtSecret = value; }
    public String getJwtHeader() { return jwtHeader; }
    public void setJwtHeader(String value) { this.jwtHeader = value; }
    public Path getStorageDirectory() { return storageDirectory; }
    public void setStorageDirectory(Path value) { this.storageDirectory = value; }
    public int getMaxFileSizeMb() { return maxFileSizeMb; }
    public void setMaxFileSizeMb(int value) { this.maxFileSizeMb = value; }
    public long getSessionTtlSeconds() { return sessionTtlSeconds; }
    public void setSessionTtlSeconds(long value) { this.sessionTtlSeconds = value; }
    public int getStatusPollIntervalMillis() { return statusPollIntervalMillis; }
    public void setStatusPollIntervalMillis(int value) { this.statusPollIntervalMillis = value; }
    public List<URI> getCallbackAllowedOrigins() { return callbackAllowedOrigins; }
    public void setCallbackAllowedOrigins(List<URI> value) { this.callbackAllowedOrigins = value; }

    public List<String> getExternalUrlAllowHosts() {
        return externalUrlAllowHosts;
    }

    public void setExternalUrlAllowHosts(List<String> externalUrlAllowHosts) {
        this.externalUrlAllowHosts = externalUrlAllowHosts;
    }

    public int getExternalDownloadConnectTimeoutSeconds() {
        return externalDownloadConnectTimeoutSeconds;
    }

    public void setExternalDownloadConnectTimeoutSeconds(int externalDownloadConnectTimeoutSeconds) {
        this.externalDownloadConnectTimeoutSeconds = externalDownloadConnectTimeoutSeconds;
    }

    public int getExternalDownloadReadTimeoutSeconds() {
        return externalDownloadReadTimeoutSeconds;
    }

    public void setExternalDownloadReadTimeoutSeconds(int externalDownloadReadTimeoutSeconds) {
        this.externalDownloadReadTimeoutSeconds = externalDownloadReadTimeoutSeconds;
    }
}
