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
import org.apache.http.entity.ByteArrayEntity;
import org.apache.http.entity.ContentType;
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

/** 每次请求使用一份 PaddleX 参数，仅向目标服务转发当前页面的 PNG。@author WangYunL */
@Component
class PaddleOcrClient {
    private static final int CONNECT_MILLIS = 4000;
    private static final int MAX_REPLY_BYTES = 4 * 1024 * 1024;
    private static final String ERROR_CODE = "errorCode";
    private final ObjectMapper json;
    private final OcrConnections connections;
    private final CloseableHttpClient http;

    PaddleOcrClient(ObjectMapper json, OcrConnections connections) {
        this.json = json;
        this.connections = connections;
        http = HttpClients.custom().disableRedirectHandling().disableAutomaticRetries().disableCookieManagement().build();
    }

    /** 健康检查使用短超时，单独的识别请求使用已保存的配置。@author WangYunL */
    void requireAvailable(OcrConnection connection) {
        HttpGet request = new HttpGet(connection.address.resolve("/health"));
        request.setConfig(requestConfig(Math.min(CONNECT_MILLIS, connection.timeoutSeconds * 1000)));
        exchange(request);
    }

    /** 关闭页面旋转和几何矫正，让上游行框使用原始 PNG 的坐标系。@author WangYunL */
    PaddleOcrResult recognize(OcrPngInput.Image image) throws JsonProcessingException {
        OcrConnection connection = connections.resolve(OcrEngine.PADDLE);
        ObjectNode payload = json.createObjectNode().put("file", image.data).put("fileType", 1)
            .put("useDocOrientationClassify", false).put("useDocUnwarping", false)
            .put("useTextlineOrientation", false).put("visualize", false);
        HttpPost request = new HttpPost(connection.address.resolve("/ocr"));
        request.setConfig(requestConfig(connection.timeoutSeconds * 1000));
        request.setEntity(new ByteArrayEntity(json.writeValueAsBytes(payload), ContentType.APPLICATION_JSON));
        return PaddleOcrResult.read(exchange(request), image.width, image.height);
    }

    private static RequestConfig requestConfig(int socketMillis) {
        return RequestConfig.custom().setConnectTimeout(CONNECT_MILLIS)
            .setConnectionRequestTimeout(CONNECT_MILLIS).setSocketTimeout(socketMillis).build();
    }

    private JsonNode exchange(HttpUriRequest request) {
        try (CloseableHttpResponse response = http.execute(request)) {
            HttpEntity entity = response.getEntity();
            if (response.getStatusLine().getStatusCode() != HttpStatus.OK.value() || entity == null) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "PaddleOCR 服务请求失败，请检查服务及模型日志");
            }
            try (InputStream input = entity.getContent()) {
                JsonNode body = json.readTree(readReply(input));
                if (body == null) {
                    throw PaddleOcrResult.invalidResponse();
                }
                JsonNode code = body.path(ERROR_CODE);
                if (!code.isIntegralNumber() || !code.canConvertToInt() || code.intValue() != 0) {
                    throw PaddleOcrResult.invalidResponse();
                }
                return body;
            }
        } catch (JsonProcessingException failure) {
            throw PaddleOcrResult.invalidResponse();
        } catch (SocketTimeoutException failure) {
            throw new ResponseStatusException(HttpStatus.GATEWAY_TIMEOUT, "PaddleOCR 服务处理超时", failure);
        } catch (IOException failure) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "无法连接 PaddleOCR 服务，请检查部署地址和服务状态", failure);
        }
    }

    private static byte[] readReply(InputStream input) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int length;
        while ((length = input.read(buffer)) != -1) {
            if (output.size() + length > MAX_REPLY_BYTES) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "PaddleOCR 识别结果超过容量");
            }
            output.write(buffer, 0, length);
        }
        return output.toByteArray();
    }

    @PreDestroy
    void close() throws IOException {
        http.close();
    }
}
