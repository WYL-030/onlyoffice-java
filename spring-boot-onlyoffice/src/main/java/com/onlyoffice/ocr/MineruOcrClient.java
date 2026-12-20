package com.onlyoffice.ocr;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** 调用自建 MinerU Tasks API，按文件状态依次上传、等待并读取正文附件。@author WangYunL */
@Component
class MineruOcrClient {
    private static final String TIER = "basic";
    private static final String TASKS = "v1/tasks";
    /** 自建 Tasks API 在健康检查和文件状态中使用的响应字段。@author WangYunL */
    private static final String STATUS = "status";
    private static final String HEALTH_OK = "ok";
    private static final String TIER_DATA = "data";
    private static final String WAITING_FILE = "waiting-file";
    private static final String UPLOAD = "upload";
    private static final String HTML_MEDIA_TYPE = "text/html";
    private static final Pattern TASK_ID = Pattern.compile("[A-Za-z0-9_-]{1,128}");
    private static final int CONNECT_MILLIS = 5000;
    private static final int POLL_MILLIS = 500;
    private static final int CHECK_MILLIS = 5000;
    private static final int CANCEL_MILLIS = 2000;

    private final ObjectMapper json;
    private final OcrConnections connections;
    private final String apiKey;

    MineruOcrClient(ObjectMapper json, OcrConnections connections,
                    @Value("${workspace.ocr.mineru-api-key}") String apiKey) {
        this.json = json;
        this.connections = connections;
        this.apiKey = apiKey.trim();
    }

    /** 检查实例是否在线并声明 Basic 档位，模型推理由实际识别验证。@author WangYunL */
    void requireBasic(OcrConnection connection) {
        URI base = connection.address;
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Math.min(CHECK_MILLIS, connection.timeoutSeconds * 1000));
        JsonNode health = getJson(base.resolve("v1/health"), deadline);
        if (!HEALTH_OK.equals(health.path(STATUS).asText())) {
            throw unavailable("MinerU 服务尚未就绪，请检查模型和服务日志");
        }
        JsonNode tiers = getJson(base.resolve("v1/tiers"), deadline);
        for (JsonNode tier : tiers.path(TIER_DATA)) {
            if (TIER.equals(tier.path("id").asText())) {
                return;
            }
        }
        throw unavailable("MinerU 服务未开放 Basic 档位，请检查启动参数");
    }

    /** 一个 PNG 对应一个上游任务，整个任务固定使用同一服务地址。@author WangYunL */
    String recognize(byte[] png) throws IOException {
        OcrConnection connection = connections.resolve(OcrEngine.MINERU);
        URI base = connection.address;
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(connection.timeoutSeconds);
        ObjectNode manifest = json.createObjectNode();
        manifest.put("tier", TIER).put("ocr_mode", "ocr").putArray("output_formats").add("html");
        manifest.putArray("files").addObject().put("file_name", "ocr.png").put("bytes", png.length);
        JsonNode created = exchange("POST", base.resolve(TASKS), "application/json", json.writeValueAsBytes(manifest),
                deadline, HttpURLConnection.HTTP_ACCEPTED, this::readJson);
        String id = created.path("task_id").asText();
        if (!TASK_ID.matcher(id).matches()) {
            throw invalidResponse();
        }
        URI task = base.resolve(TASKS + "/" + id);
        boolean completed = false;
        try {
            JsonNode file = onlyFile(created);
            String fileId = file.path("file_id").asText();
            if (fileId.isEmpty()) {
                throw invalidResponse();
            }
            if (WAITING_FILE.equals(file.path(STATUS).asText()) && file.path(UPLOAD).isObject()) {
                URI upload = localLink(base, file.path(UPLOAD).path("url").asText());
                exchange("PUT", upload, "application/octet-stream", png, deadline, HttpURLConnection.HTTP_OK,
                        (input, type) -> null);
            }
            URI result = awaitResult(base, task, fileId, deadline);
            completed = true;
            return exchange("GET", result, null, null, deadline, HttpURLConnection.HTTP_OK, (input, type) -> {
                if (type == null || !type.toLowerCase(Locale.ROOT).startsWith(HTML_MEDIA_TYPE)) {
                    throw invalidResponse();
                }
                return MineruOcrResponse.readHtml(input);
            });
        } finally {
            if (!completed) {
                cancel(task);
            }
        }
    }

    private URI awaitResult(URI base, URI task, String fileId, long deadline) {
        while (true) {
            JsonNode file = onlyFile(getJson(task, deadline));
            if (!fileId.equals(file.path("file_id").asText())) {
                throw invalidResponse();
            }
            switch (file.path(STATUS).asText()) {
                case "completed":
                    return localLink(base, file.path("result_url").asText());
                case "failed":
                case "canceled":
                    throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "MinerU 未能完成识别，请检查服务日志");
                case WAITING_FILE:
                case "pending":
                case "running":
                    waitBeforePoll(deadline);
                    break;
                default:
                    throw invalidResponse();
            }
        }
    }

    private JsonNode getJson(URI uri, long deadline) {
        return exchange("GET", uri, null, null, deadline, HttpURLConnection.HTTP_OK, this::readJson);
    }

    private JsonNode readJson(InputStream input, String type) throws IOException {
        JsonNode result = MineruOcrResponse.readStatus(json, input);
        if (result == null || !result.isObject()) {
            throw invalidResponse();
        }
        return result;
    }

    private static JsonNode onlyFile(JsonNode response) {
        JsonNode files = response.path("files");
        if (!files.isArray() || files.size() != 1) {
            throw invalidResponse();
        }
        return files.get(0);
    }

    private URI localLink(URI base, String value) {
        try {
            URI link = base.resolve(value).normalize();
            if (!value.isEmpty() && httpAddress(link) && link.getFragment() == null
                    && base.getScheme().equalsIgnoreCase(link.getScheme())
                    && base.getHost().equalsIgnoreCase(link.getHost()) && port(base) == port(link)
                    && link.getPath().startsWith(base.getPath() + "v1/")) {
                return link;
            }
        } catch (IllegalArgumentException invalidUri) {
            throw invalidResponse();
        }
        throw invalidResponse();
    }

    private static boolean httpAddress(URI address) {
        return ("http".equalsIgnoreCase(address.getScheme()) || "https".equalsIgnoreCase(address.getScheme()))
                && address.getHost() != null && address.getUserInfo() == null;
    }

    private static int port(URI uri) {
        return uri.getPort() >= 0 ? uri.getPort() : ("https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80);
    }

    private static int remainingMillis(long deadline) {
        long millis = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
        if (millis < 1) {
            throw new ResponseStatusException(HttpStatus.GATEWAY_TIMEOUT, "MinerU 识别超时，请检查服务负载或调整超时");
        }
        return (int) millis;
    }

    private static void waitBeforePoll(long deadline) {
        try {
            Thread.sleep(Math.min(POLL_MILLIS, remainingMillis(deadline)));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw unavailable("MinerU 识别请求已中断");
        }
    }

    private void cancel(URI task) {
        try {
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(CANCEL_MILLIS);
            exchange("POST", URI.create(task + "/cancel"), null, null, deadline, HttpURLConnection.HTTP_OK,
                    (input, type) -> null);
        } catch (ResponseStatusException unavailable) {
            // 上游可能已结束或离线，保留主流程的报错。@author WangYunL
        }
    }

    private <T> T exchange(String method, URI uri, String mediaType, byte[] body, long deadline,
                           int expectedStatus, Reply<T> reply) {
        HttpURLConnection connection = null;
        try {
            int remaining = remainingMillis(deadline);
            connection = (HttpURLConnection) uri.toURL().openConnection(Proxy.NO_PROXY);
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(Math.min(CONNECT_MILLIS, remaining));
            connection.setReadTimeout(remaining);
            connection.setRequestMethod(method);
            if (!apiKey.isEmpty() && connections.defaultMineruOrigin(uri)) {
                connection.setRequestProperty("Authorization", "Bearer " + apiKey);
            }
            if (body != null) {
                connection.setDoOutput(true);
                connection.setFixedLengthStreamingMode(body.length);
                connection.setRequestProperty("Content-Type", mediaType);
                try (OutputStream output = connection.getOutputStream()) {
                    output.write(body);
                }
            }
            int status = connection.getResponseCode();
            if (status != expectedStatus) {
                throw rejected(status);
            }
            try (InputStream input = connection.getInputStream()) {
                T result = reply.read(input, connection.getContentType());
                remainingMillis(deadline);
                return result;
            }
        } catch (SocketTimeoutException timeout) {
            throw new ResponseStatusException(HttpStatus.GATEWAY_TIMEOUT, "MinerU 请求超时，请检查服务负载或调整超时", timeout);
        } catch (ConnectException | UnknownHostException offline) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "无法连接 MinerU，请检查服务地址和运行状态", offline);
        } catch (IOException failure) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "无法读取 MinerU 响应，请检查服务日志", failure);
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static ResponseStatusException rejected(int status) {
        if (status == HttpURLConnection.HTTP_UNAUTHORIZED || status == HttpURLConnection.HTTP_FORBIDDEN) {
            return unavailable("MinerU 拒绝访问，请检查工作台配置的服务密钥");
        }
        if (status == HttpURLConnection.HTTP_NOT_FOUND) {
            return unavailable("MinerU 接口或结果不存在，请检查 Tasks API 地址和版本");
        }
        if (status == HttpURLConnection.HTTP_UNAVAILABLE || status == HttpStatus.TOO_MANY_REQUESTS.value()) {
            return unavailable("MinerU 服务当前不可用，请检查模型是否就绪");
        }
        return new ResponseStatusException(HttpStatus.BAD_GATEWAY, "MinerU 请求失败（HTTP " + status + "），请检查服务日志");
    }

    private static ResponseStatusException unavailable(String message) {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, message);
    }

    private static ResponseStatusException invalidResponse() {
        return new ResponseStatusException(HttpStatus.BAD_GATEWAY, "MinerU 返回了无效的识别响应");
    }

    /** 让状态和附件解码沿用同一连接和超时处理。@author WangYunL */
    @FunctionalInterface
    private interface Reply<T> {
        /**
         * 在连接仍打开时解析上游响应。
         *
         * @param input 上游响应流
         * @param contentType 响应媒体类型
         * @return 解析结果
         * @throws IOException 读取响应失败
         * @author WangYunL
         */
        T read(InputStream input, String contentType) throws IOException;
    }
}
