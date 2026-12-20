package com.onlyoffice.ocr;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.apache.http.HttpEntity;
import org.apache.http.client.config.RequestConfig;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpGet;
import org.apache.http.client.methods.HttpPost;
import org.apache.http.client.methods.HttpUriRequest;
import org.apache.http.entity.ContentType;
import org.apache.http.entity.StringEntity;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.HttpClients;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import javax.annotation.PreDestroy;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.util.Base64;

/** 每次识别读取一份 Ollama 参数，复用 HTTP 客户端并在调用完成后关闭响应。@author WangYunL */
@Component
class XiaomiOcrClient {
    private static final String DONE_REASON = "done_reason";
    private static final String OUTPUT_LENGTH = "length";
    private static final int HTTP_REDIRECTION_START = 300;
    private static final int CONNECT_MILLIS = 4000;
    private static final int MAX_REPLY_BYTES = 1024 * 1024;
    private static final String PAGE_PROMPT = "Transcribe the document in reading order. Use Markdown for prose, OTSL for tables, "
        + "and LaTeX for formulas. Preserve the printed labels, symbols, and numbers.";
    private static final String LINE_PROMPT = "Transcribe this single cropped line exactly. Keep all text, punctuation, currency symbols, "
        + "and digits. Return only what is visible, without Markdown or commentary.";
    private final ObjectMapper json;
    private final OcrConnections connections;
    private final CloseableHttpClient http;

    XiaomiOcrClient(ObjectMapper json, OcrConnections connections) {
        this.json = json;
        this.connections = connections;
        http = HttpClients.custom().disableRedirectHandling().disableAutomaticRetries().disableCookieManagement().build();
    }

    /** 只查询本机已安装的模型清单，连接检查不触发推理或拉取权重。@author WangYunL */
    void requireModel(OcrConnection connection) {
        HttpGet request = new HttpGet(connection.address.resolve("/api/tags"));
        request.setConfig(requestConfig(Math.min(CONNECT_MILLIS, connection.timeoutSeconds * 1000)));
        JsonNode models = exchange(request, connection.model).path("models");
        if (models.isArray()) {
            for (JsonNode entry : models) {
                if (connection.model.equals(entry.path("name").asText()) || connection.model.equals(entry.path("model").asText())) {
                    return;
                }
            }
        }
        throw missingModel(connection.model);
    }

    String recognize(byte[] png, boolean line) {
        OcrConnection connection = connections.resolve(OcrEngine.XIAOMI);
        ObjectNode payload = json.createObjectNode().put("model", connection.model).put("stream", false).put("think", false);
        payload.putArray("messages").addObject().put("role", "user").put("content", line ? LINE_PROMPT : PAGE_PROMPT)
            .putArray("images").add(Base64.getEncoder().encodeToString(png));
        payload.putObject("options").put("temperature", 0).put("top_p", 0.8).put("repeat_penalty", 1)
            .put("num_ctx", line ? 4096 : 8192).put("num_predict", line ? 512 : 4096);
        HttpPost request = new HttpPost(connection.address.resolve("/api/chat"));
        request.setConfig(requestConfig(connection.timeoutSeconds * 1000));
        request.setEntity(new StringEntity(payload.toString(), ContentType.APPLICATION_JSON));

        JsonNode reply = exchange(request, connection.model);
        JsonNode content = reply.path("message").path("content");
        if (OUTPUT_LENGTH.equals(reply.path(DONE_REASON).asText())) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "小米 OCR 的识别结果达到输出上限");
        }
        if (!content.isTextual()) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "小米 OCR 返回了无效的识别结果");
        }
        return content.textValue();
    }

    private static RequestConfig requestConfig(int socketMillis) {
        return RequestConfig.custom().setConnectTimeout(CONNECT_MILLIS)
            .setConnectionRequestTimeout(CONNECT_MILLIS).setSocketTimeout(socketMillis).build();
    }

    /** 区分服务未就绪、请求超时和响应格式错误，界面可以给出对应的处理提示。@author WangYunL */
    private JsonNode exchange(HttpUriRequest request, String model) {
        try (CloseableHttpResponse response = http.execute(request)) {
            int status = response.getStatusLine().getStatusCode();
            if (status == HttpStatus.NOT_FOUND.value()) {
                throw missingModel(model);
            }
            if (status < HttpStatus.OK.value() || status >= HTTP_REDIRECTION_START) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Ollama 请求失败（HTTP " + status + "）");
            }
            HttpEntity entity = response.getEntity();
            if (entity == null) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Ollama 返回了空响应");
            }
            try (InputStream input = entity.getContent()) {
                JsonNode body = json.readTree(readReply(input));
                if (body == null || !body.isObject()) {
                    throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Ollama 返回了无效数据");
                }
                return body;
            }
        } catch (SocketTimeoutException e) {
            throw new ResponseStatusException(HttpStatus.GATEWAY_TIMEOUT, "小米 OCR 响应超时，请重试或检查推理服务", e);
        } catch (JsonProcessingException e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Ollama 响应无法解析", e);
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "无法连接小米 OCR，请检查 Ollama 服务", e);
        }
    }

    private static byte[] readReply(InputStream input) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = input.read(buffer)) != -1) {
            if (output.size() + count > MAX_REPLY_BYTES) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Ollama 返回的数据超过容量限制");
            }
            output.write(buffer, 0, count);
        }
        return output.toByteArray();
    }

    private static ResponseStatusException missingModel(String model) {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Ollama 中未找到模型 " + model);
    }

    @PreDestroy
    void close() throws IOException {
        http.close();
    }
}
