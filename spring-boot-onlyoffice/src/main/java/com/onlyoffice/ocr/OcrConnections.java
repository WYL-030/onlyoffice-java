package com.onlyoffice.ocr;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.net.URI;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;

/** 合并部署默认值和设置覆盖，并统一约束后端可连接的 OCR 目标。@author WangYunL */
@Service
class OcrConnections {
    private final OcrSettingsStore store;
    private final Map<OcrEngine, OcrConnection> defaults = new EnumMap<>(OcrEngine.class);
    private final URI[] allowedOrigins;

    OcrConnections(OcrSettingsStore store,
                   @Value("${workspace.ocr.xiaomi-url}") String xiaomiUrl,
                   @Value("${workspace.ocr.xiaomi-model}") String xiaomiModel,
                   @Value("${workspace.ocr.xiaomi-timeout-seconds}") int xiaomiTimeout,
                   @Value("${workspace.ocr.mineru-url}") String mineruUrl,
                   @Value("${workspace.ocr.mineru-timeout-seconds}") int mineruTimeout,
                   @Value("${workspace.ocr.paddle-url}") String paddleUrl,
                   @Value("${workspace.ocr.paddle-timeout-seconds}") int paddleTimeout,
                   @Value("${workspace.ocr.allowed-origins:}") String allowedOrigins) {
        this.store = store;
        defaults.put(OcrEngine.XIAOMI, new OcrConnection(OcrEngine.XIAOMI, xiaomiUrl, xiaomiModel, xiaomiTimeout));
        defaults.put(OcrEngine.MINERU, new OcrConnection(OcrEngine.MINERU, mineruUrl, "", mineruTimeout));
        defaults.put(OcrEngine.PADDLE, new OcrConnection(OcrEngine.PADDLE, paddleUrl, "", paddleTimeout));
        this.allowedOrigins = Arrays.stream(allowedOrigins.split(","))
            .filter(value -> !value.trim().isEmpty()).map(value -> OcrConnection.address(OcrEngine.XIAOMI, value))
            .toArray(URI[]::new);
    }

    OcrConnection resolve(OcrEngine engine) {
        try {
            JsonNode saved = store.connection(engine);
            return saved.isMissingNode() ? defaults.get(engine) : candidate(engine, saved);
        } catch (IOException failure) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "无法读取 OCR 服务设置", failure);
        }
    }

    OcrConnection candidate(OcrEngine engine, JsonNode input) {
        OcrConnection value = OcrConnection.read(engine, input);
        if (!allowed(engine, value.address)) {
            throw OcrConnection.invalid("此 OCR 服务地址未列入部署允许范围，请联系部署管理员");
        }
        return value;
    }

    Map<String, Object> describe() throws IOException {
        Map<String, Object> result = new LinkedHashMap<>();
        JsonNode saved = store.connections();
        for (Map.Entry<OcrEngine, OcrConnection> entry : defaults.entrySet()) {
            OcrEngine engine = entry.getKey();
            JsonNode override = saved.path(engine.id);
            Map<String, Object> values = new LinkedHashMap<>(entry.getValue().describe());
            if (!override.isMissingNode()) {
                values.putAll(OcrConnection.read(engine, override).describe());
            }
            values.put("overridden", !override.isMissingNode());
            result.put(engine.id, values);
        }
        return result;
    }

    /** MinerU 密钥只随部署时指定的服务源发送。@author WangYunL */
    boolean defaultMineruOrigin(URI address) {
        return sameOrigin(defaults.get(OcrEngine.MINERU).address, address);
    }

    private boolean allowed(OcrEngine engine, URI address) {
        if (sameOrigin(defaults.get(engine).address, address)) {
            return true;
        }
        for (URI allowed : allowedOrigins) {
            if (sameOrigin(allowed, address)) {
                return true;
            }
        }
        return false;
    }

    private static boolean sameOrigin(URI left, URI right) {
        return left.getScheme().equalsIgnoreCase(right.getScheme())
            && left.getHost().equalsIgnoreCase(right.getHost()) && port(left) == port(right);
    }

    private static int port(URI value) {
        return value.getPort() >= 0 ? value.getPort() : "https".equalsIgnoreCase(value.getScheme()) ? 443 : 80;
    }
}
