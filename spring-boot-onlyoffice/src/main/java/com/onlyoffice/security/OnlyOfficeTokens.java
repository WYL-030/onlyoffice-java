package com.onlyoffice.security;

import com.onlyoffice.config.OnlyOfficeProperties;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;

/** 校验 Document Server 回调和会话文件签名。@author WangYunL */
@Component
public class OnlyOfficeTokens {
    private static final String BEARER_PREFIX = "Bearer ";
    private static final int MAX_TOKEN_LENGTH = 65536;
    private static final int JWT_PART_COUNT = 3;
    private static final int SIGNATURE_INDEX = 2;
    private static final String DOT = ".";
    private static final String ALGORITHM_CLAIM = "alg";
    private static final String SIGNING_ALGORITHM = "HS256";
    private static final String EXPIRATION_CLAIM = "exp";
    private static final String NOT_BEFORE_CLAIM = "nbf";
    private static final String OPERATION_CLAIM = "operation";
    private static final String CALLBACK = "callback";
    private static final String KEY = "key";
    private static final String STATUS = "status";
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();
    private static final String JWT_HEADER = ENCODER.encodeToString(
        "{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
    private final SecretKeySpec secret;
    private final ObjectMapper json;

    OnlyOfficeTokens(OnlyOfficeProperties properties, ObjectMapper json) {
        this.secret = new SecretKeySpec(properties.getJwtSecret().getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        this.json = json;
    }

    public String jwt(Map<String, Object> payload) {
        try {
            String raw = JWT_HEADER + "." + ENCODER.encodeToString(json.writeValueAsBytes(payload));
            return raw + "." + ENCODER.encodeToString(sign(raw));
        } catch (IOException e) {
            throw new IllegalStateException("无法生成 OnlyOffice JWT", e);
        }
    }

    /** 以签名后的回调字段为准，并检查 JSON 请求中的对应值。@author WangYunL */
    public JsonNode verifiedCallback(JsonNode body, String header) throws IOException {
        String token = body.path("token").asText("");
        if (header != null && !header.isEmpty()) {
            if (!header.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
                throw new IllegalArgumentException("回调 JWT 请求头无效");
            }
            token = header.substring(BEARER_PREFIX.length()).trim();
        }
        if (token.length() > MAX_TOKEN_LENGTH) {
            throw new IllegalArgumentException("回调 JWT 长度无效");
        }
        String[] parts = token.split("\\.", -1);
        if (parts.length != JWT_PART_COUNT || !MessageDigest.isEqual(
                sign(parts[0] + DOT + parts[1]), DECODER.decode(parts[SIGNATURE_INDEX]))) {
            throw new IllegalArgumentException("回调 JWT 签名无效");
        }
        JsonNode options = json.readTree(DECODER.decode(parts[0]));
        JsonNode claims = json.readTree(DECODER.decode(parts[1]));
        if (options == null || claims == null || !options.isObject() || !claims.isObject()
                || !SIGNING_ALGORITHM.equals(options.path(ALGORITHM_CLAIM).asText())) {
            throw new IllegalArgumentException("回调 JWT 结构无效");
        }
        long now = Instant.now().getEpochSecond();
        boolean expired = claims.has(EXPIRATION_CLAIM) && (!claims.path(EXPIRATION_CLAIM).isIntegralNumber()
            || claims.path(EXPIRATION_CLAIM).asLong() <= now);
        boolean premature = claims.has(NOT_BEFORE_CLAIM) && (!claims.path(NOT_BEFORE_CLAIM).isIntegralNumber()
            || claims.path(NOT_BEFORE_CLAIM).asLong() > now);
        boolean wrongPurpose = claims.has(OPERATION_CLAIM) && !CALLBACK.equals(claims.path(OPERATION_CLAIM).asText());
        if (expired || premature || wrongPurpose) {
            throw new IllegalArgumentException("回调 JWT 时效或用途无效");
        }
        JsonNode payload = claims.has("payload") ? claims.path("payload") : claims;
        if (!payload.isObject() || !payload.path(KEY).isTextual() || !payload.path(STATUS).isIntegralNumber()) {
            throw new IllegalArgumentException("回调 JWT 缺少文档键或状态");
        }
        for (String field : new String[]{"key", "status", "url", "userdata", "filetype"}) {
            if (body.hasNonNull(field) && !body.path(field).asText().equals(payload.path(field).asText())) {
                throw new IllegalArgumentException("回调 JSON 与签名信息不一致");
            }
        }
        return payload;
    }

    public String downloadSignature(String key, long expireAt) {
        return ENCODER.encodeToString(sign("file:" + key + ":" + expireAt));
    }

    public boolean validDownload(String key, long expireAt, String signature) {
        return expireAt >= System.currentTimeMillis() && same(downloadSignature(key, expireAt), signature);
    }

    public static boolean same(String expected, String actual) {
        return actual != null && MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
            actual.getBytes(StandardCharsets.UTF_8));
    }

    private byte[] sign(String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(secret);
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("无法初始化 OnlyOffice 签名", e);
        }
    }
}
