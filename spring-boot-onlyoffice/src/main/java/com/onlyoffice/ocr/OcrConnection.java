package com.onlyoffice.ocr;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.config.OnlyOfficeProperties;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;

/** 不可变的 OCR 请求参数，统一校验界面输入和部署默认值。@author WangYunL */
final class OcrConnection {
    private static final String ADDRESS = "address";
    private static final String TIMEOUT = "timeoutSeconds";
    private static final String MODEL = "model";
    private static final int MAX_MODEL_LENGTH = 200;
    private static final int MAX_TIMEOUT_SECONDS = 600;
    private static final int MAX_ADDRESS_LENGTH = 1024;
    final URI address;
    final String model;
    final int timeoutSeconds;

    OcrConnection(OcrEngine engine, String address, String model, int timeoutSeconds) {
        this.address = address(engine, address);
        this.model = model.trim();
        boolean invalidModel = this.model.isEmpty() || this.model.length() > MAX_MODEL_LENGTH;
        if (engine == OcrEngine.XIAOMI && invalidModel) {
            throw invalid("请输入有效的小米 OCR 模型名称");
        }
        if (timeoutSeconds < 1 || timeoutSeconds > MAX_TIMEOUT_SECONDS) {
            throw invalid("OCR 超时须为 1 至 600 秒");
        }
        this.timeoutSeconds = timeoutSeconds;
    }

    static OcrConnection read(OcrEngine engine, JsonNode input) {
        // 拆开类型校验，保留仅小米需要模型名及原有整数范围。@author WangYunL
        JsonNode timeout = input.path(TIMEOUT);
        boolean validTimeout = timeout.isIntegralNumber() && timeout.canConvertToInt();
        boolean validModel = engine != OcrEngine.XIAOMI || input.path(MODEL).isTextual();
        boolean validAddress = input.isObject() && input.path(ADDRESS).isTextual();
        if (!validAddress || !validTimeout || !validModel) {
            throw invalid("请填写完整的 OCR 服务参数");
        }
        return new OcrConnection(engine, input.path(ADDRESS).textValue(),
            engine == OcrEngine.XIAOMI ? input.path(MODEL).textValue() : "", timeout.intValue());
    }

    Map<String, Object> describe() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put(ADDRESS, address.toASCIIString());
        result.put(TIMEOUT, timeoutSeconds);
        if (!model.isEmpty()) {
            result.put(MODEL, model);
        }
        return result;
    }

    /** MinerU 可部署在路径前缀下，其他引擎使用各自服务的根地址。@author WangYunL */
    static URI address(OcrEngine engine, String value) {
        URI address;
        try {
            String input = value.trim();
            if (input.length() > MAX_ADDRESS_LENGTH) {
                throw new IllegalArgumentException();
            }
            address = URI.create(input).normalize();
        } catch (IllegalArgumentException failure) {
            throw invalid("OCR 服务地址无效");
        }
        if (!OnlyOfficeProperties.isHttpAddress(address) || address.getRawQuery() != null) {
            throw invalid("请填写有效的 HTTP 或 HTTPS OCR 服务地址");
        }
        String path = address.getRawPath();
        boolean root = path.isEmpty() || "/".equals(path);
        if (engine != OcrEngine.MINERU && !root) {
            throw invalid("请填写有效的 HTTP 或 HTTPS OCR 服务地址");
        }
        return engine == OcrEngine.MINERU
            ? URI.create(address.toASCIIString().replaceAll("/+$", "") + "/")
            : address.resolve("/");
    }

    static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
