package com.onlyoffice.integration.documentserver;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onlyoffice.config.OnlyOfficeProperties;
import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.security.OnlyOfficeTokens;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 负责 Document Server 命令、健康检查和保存产物下载。@author WangYunL */
@Component
public class DocumentServerClient {
    private static final String CONVERSION_COMPLETED_FIELD = "endConvert";
    private static final int UTF8_CODE_PAGE = 65001;
    private static final int COMPARISON_TIMEOUT_MILLIS = 120000;
    private static final String BUILDER_END_FIELD = "end";
    private static final String ERROR_FIELD = "error";

    private final OnlyOfficeProperties properties;
    private final OnlyOfficeTokens tokens;
    private final ObjectMapper json;
    private final List<URI> fileOrigins;
    private final String serverBase;

    DocumentServerClient(OnlyOfficeProperties properties, OnlyOfficeTokens tokens, ObjectMapper json) {
        this.properties = properties;
        this.tokens = tokens;
        this.json = json;
        this.serverBase = OnlyOfficeProperties.base(properties.getDocumentServerInternalUrl());
        this.fileOrigins = new ArrayList<>();
        fileOrigins.add(properties.getDocumentServerUrl());
        fileOrigins.add(properties.getDocumentServerInternalUrl());
        fileOrigins.addAll(properties.getCallbackAllowedOrigins());
    }

    public boolean available() {
        try {
            HttpURLConnection connection = connect(URI.create(serverBase + "/healthcheck"), 3000);
            try {
                return connection.getResponseCode() == HttpURLConnection.HTTP_OK
                    && response(connection).asBoolean(false);
            } finally {
                connection.disconnect();
            }
        } catch (IOException e) {
            return false;
        }
    }

    public int forceSave(String key, String requestId) throws IOException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("c", "forcesave");
        body.put("key", key);
        body.put("userdata", requestId);
        body.put("token", tokens.jwt(body));
        byte[] bytes = json.writeValueAsBytes(body);
        Integer result = sendCommand("/command", key, bytes);
        if (result == null) {
            result = sendCommand("/coauthoring/CommandService.ashx", key, bytes);
        }
        if (result == null) {
            throw new IOException("Document Server 没有提供命令服务");
        }
        return result.intValue();
    }

    private Integer sendCommand(String path, String key, byte[] bytes) throws IOException {
        HttpURLConnection connection = connect(URI.create(serverBase + path + "?shardkey=" + key), 10000);
        try {
            postJson(connection, bytes);
            int code = connection.getResponseCode();
            if (code == HttpURLConnection.HTTP_NOT_FOUND) {
                return null;
            }
            if (code != HttpURLConnection.HTTP_OK) {
                throw new IOException("Document Server 命令请求失败，HTTP " + code);
            }
            JsonNode error = response(connection).path("error");
            if (!error.isIntegralNumber() || !error.canConvertToInt()) {
                throw new IOException("Document Server 命令响应无效");
            }
            return error.intValue();
        } finally {
            connection.disconnect();
        }
    }

    /** 向文档服务同步提交签名转换请求，返回仅供服务端下载的产物地址。@author WangYunL */
    public String convertToPdf(String key, String sourceUrl, DocumentFormat format, String title) throws IOException {
        return convert(key, sourceUrl, format, DocumentFormat.PDF, title);
    }

    /** PDF 与可编辑副本共用签名转换协议。@author WangYunL */
    public String convert(String key, String sourceUrl, DocumentFormat format, DocumentFormat output, String title)
        throws IOException {
        return convert(key, sourceUrl, format, output, title, null);
    }

    /** 分享 PDF 的水印随转换参数签名，普通转换继续使用既有请求。@author WangYunL */
    public String convert(String key, String sourceUrl, DocumentFormat format, DocumentFormat output, String title,
                          JsonNode watermark)
        throws IOException {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("async", false);
        request.put("filetype", format.extension());
        request.put("key", key);
        request.put("outputtype", output.extension());
        request.put("title", title);
        request.put("url", sourceUrl);
        if (watermark != null) {
            request.put("watermark", watermark);
        }
        if (format == DocumentFormat.TXT || format == DocumentFormat.CSV) {
            request.put("codePage", UTF8_CODE_PAGE);
        }
        request.put("token", tokens.jwt(request));
        HttpURLConnection connection = connect(URI.create(serverBase + "/converter?shardkey=" + key), 60000);
        try {
            postJson(connection, json.writeValueAsBytes(request));
            int status = connection.getResponseCode();
            if (status != HttpURLConnection.HTTP_OK) {
                throw new IOException("Document Server 转换请求失败，HTTP " + status);
            }
            JsonNode result = response(connection);
            String fileUrl = result.path("fileUrl").asText();
            if (!result.path(CONVERSION_COMPLETED_FIELD).asBoolean(false) || fileUrl.isEmpty()) {
                throw new DocumentConversionException(result.path(ERROR_FIELD).asInt());
            }
            return fileUrl;
        } finally {
            connection.disconnect();
        }
    }

    /** 同步生成带修订的 DOCX，结果地址仍须由受限下载方法校验。@author WangYunL */
    public String compareDocuments(String scriptUrl, String revisedUrl) throws IOException {
        Map<String, Object> arguments = new LinkedHashMap<>();
        arguments.put("revised", revisedUrl);
        return buildWord(scriptUrl, arguments, "comparison.docx", "Document Builder 未返回完整修订稿，请检查比较脚本、DOCX 格式及取件地址");
    }

    /** 清稿在文档服务内处理 Word 原生修订，继续使用受限结果下载。@author WangYunL */
    public String cleanReviewedDocument(String scriptUrl, boolean accept, boolean removeComments) throws IOException {
        Map<String, Object> arguments = new LinkedHashMap<>();
        arguments.put("accept", accept);
        arguments.put("removeComments", removeComments);
        return buildWord(scriptUrl, arguments, "clean.docx", "Document Builder 未返回清稿，请检查 DOCX 和服务状态");
    }

    private String buildWord(String scriptUrl, Map<String, Object> arguments, String filename, String missing) throws IOException {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("async", false);
        request.put("url", scriptUrl);
        request.put("argument", arguments);
        JsonNode result = sendBuilderRequest(request);
        String key = result.path("key").asText("");
        if (!result.path(BUILDER_END_FIELD).asBoolean(false) && !key.isEmpty()) {
            // 部分代理会提早返回任务号，仅查询同一任务一次，避免重复生成修订稿。@author WangYunL
            Map<String, Object> statusRequest = new LinkedHashMap<>();
            statusRequest.put("async", false);
            statusRequest.put("key", key);
            result = sendBuilderRequest(statusRequest);
        }
        String resultUrl = result.path("urls").path(filename).asText("");
        if (!result.path(BUILDER_END_FIELD).asBoolean(false) || resultUrl.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, missing);
        }
        return resultUrl;
    }

    /** 只向浏览器暴露文档服务器的协议状态或数字错误码，签名 URL 不进入错误消息。@author WangYunL */
    private JsonNode sendBuilderRequest(Map<String, Object> request) throws IOException {
        request.put("token", tokens.jwt(request));
        HttpURLConnection connection = connect(URI.create(serverBase + "/docbuilder"), COMPARISON_TIMEOUT_MILLIS);
        try {
            postJson(connection, json.writeValueAsBytes(request));
            int status = connection.getResponseCode();
            if (status != HttpURLConnection.HTTP_OK) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Document Builder 请求失败，HTTP " + status);
            }
            JsonNode result = response(connection);
            if (result.path(ERROR_FIELD).asInt(0) != 0) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                    "Document Builder 未能生成 Word 文件，错误码 " + result.path(ERROR_FIELD).asInt());
            }
            return result;
        } finally {
            connection.disconnect();
        }
    }

    /** 发送命令及转换使用的 JSON 请求，声明接收 JSON 协议响应。@author WangYunL */
    private void postJson(HttpURLConnection connection, byte[] bytes) throws IOException {
        connection.setRequestMethod("POST");
        connection.setDoOutput(true);
        connection.setRequestProperty("Content-Type", MediaType.APPLICATION_JSON_VALUE);
        connection.setRequestProperty("Accept", MediaType.APPLICATION_JSON_VALUE);
        connection.setFixedLengthStreamingMode(bytes.length);
        try (OutputStream stream = connection.getOutputStream()) {
            stream.write(bytes);
        }
    }

    /** 仅从配置的 Document Server 下载，连接失败和服务端错误允许重试。@author WangYunL */
    public void download(String signedUrl, FileReceiver receiver) throws IOException {
        URI url = rewriteFileUrl(signedUrl);
        for (int attempt = 1; ; attempt++) {
            try {
                downloadOnce(url, receiver);
                return;
            } catch (IOException e) {
                if (attempt == 3) {
                    throw e;
                }
            }
        }
    }

    private void downloadOnce(URI url, FileReceiver receiver) throws IOException {
        HttpURLConnection connection = connect(url, 60000);
        try {
            int code = connection.getResponseCode();
            if (code >= HttpURLConnection.HTTP_INTERNAL_ERROR) {
                throw new IOException("Document Server 文件下载暂时失败，HTTP " + code);
            }
            if (code != HttpURLConnection.HTTP_OK) {
                throw new IllegalArgumentException("Document Server 文件下载失败，HTTP " + code);
            }
            long length = connection.getContentLengthLong();
            if (length > properties.maxFileSizeBytes()) {
                throw new IllegalArgumentException("回调文件超过大小限制");
            }
            String mediaType = connection.getContentType();
            if (mediaType != null && mediaType.toLowerCase(Locale.ROOT).startsWith(MediaType.TEXT_HTML_VALUE)) {
                throw new IllegalArgumentException("Document Server 返回了网页，无法作为文档保存");
            }
            try (InputStream input = connection.getInputStream()) {
                receiver.receive(input, length);
            }
        } finally {
            connection.disconnect();
        }
    }

    private URI rewriteFileUrl(String value) {
        URI address = URI.create(value);
        if (!OnlyOfficeProperties.isHttpAddress(address) || address.getRawPath().isEmpty()
            || !address.normalize().getRawPath().equals(address.getRawPath())) {
            throw new IllegalArgumentException("回调文件地址无效");
        }
        boolean allowed = false;
        int prefixLength = 0;
        for (URI origin : fileOrigins) {
            if (sameOrigin(origin, address)) {
                allowed = true;
                String prefix = origin.getRawPath().replaceFirst("/+$", "");
                if (address.getRawPath().startsWith(prefix + "/")) {
                    prefixLength = Math.max(prefixLength, prefix.length());
                }
            }
        }
        if (!allowed) {
            throw new IllegalArgumentException("回调文件地址不属于已配置的 Document Server");
        }
        String query = address.getRawQuery();
        return URI.create(serverBase + address.getRawPath().substring(prefixLength) + (query == null ? "" : "?" + query));
    }

    private static boolean sameOrigin(URI first, URI second) {
        return first.getScheme().equalsIgnoreCase(second.getScheme())
            && first.getHost().equalsIgnoreCase(second.getHost()) && port(first) == port(second);
    }

    private static int port(URI uri) {
        return uri.getPort() >= 0 ? uri.getPort() : "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }

    private HttpURLConnection connect(URI address, int timeout) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) address.toURL().openConnection();
        connection.setConnectTimeout(Math.min(timeout, 5000));
        connection.setReadTimeout(timeout);
        connection.setInstanceFollowRedirects(false);
        connection.setUseCaches(false);
        return connection;
    }

    private JsonNode response(HttpURLConnection connection) throws IOException {
        try (InputStream input = connection.getInputStream(); ByteArrayOutputStream buffer = new ByteArrayOutputStream()) {
            byte[] bytes = new byte[1024];
            int count;
            while ((count = input.read(bytes)) != -1) {
                if (buffer.size() + count > 4096) {
                    throw new IOException("Document Server 返回的 JSON 超过长度限制");
                }
                buffer.write(bytes, 0, count);
            }
            JsonNode body = json.readTree(buffer.toByteArray());
            if (body == null || body.isMissingNode()) {
                throw new IOException("Document Server 没有返回 JSON");
            }
            return body;
        }
    }

    /** 将产物流交给本地存储，避免在内存中缓存完整文档。@author WangYunL */
    public interface FileReceiver {

        /**
         * 接收服务端文件数据和声明的字节数。缺少长度头时字节数为 -1。
         *
         * @param input 文件读取流
         * @param expectedSize 服务端声明的文件字节数
         * @throws IOException 接收或写入失败
         */
        void receive(InputStream input, long expectedSize) throws IOException;
    }
}
