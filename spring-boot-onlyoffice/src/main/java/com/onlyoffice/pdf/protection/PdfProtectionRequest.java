package com.onlyoffice.pdf.protection;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.pdf.copy.PdfCopyService;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.time.Instant;

/** 校验加密规格、来源版本及 PDF 密码长度。@author WangYunL */
final class PdfProtectionRequest {
    static final int AES_128 = 128;
    static final int AES_256 = 256;
    private static final int LEGACY_MAX_BYTES = 32;
    private static final int MODERN_MAX_BYTES = 127;
    private static final int FIRST_ASCII = 0x20;
    private static final int LAST_ASCII = 0x7e;
    final Instant updatedAt;
    final String password;

    private PdfProtectionRequest(Instant updatedAt, String password) {
        this.updatedAt = updatedAt;
        this.password = password;
    }

    static PdfProtectionRequest read(JsonNode request, int supportedBits) {
        JsonNode bits = request.path("keyBits");
        if (!bits.isIntegralNumber() || !bits.canConvertToInt() || bits.intValue() != supportedBits) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "可用的 PDF 加密规格已改变，请重新打开下载窗口");
        }
        JsonNode value = request.path("password");
        String password = value.isTextual() ? value.textValue() : "";
        if (password.trim().isEmpty() || password.codePoints().anyMatch(PdfProtectionRequest::invalidCharacter)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请输入有效的 PDF 打开密码");
        }
        boolean invalidLegacy = password.length() > LEGACY_MAX_BYTES || password.chars().anyMatch(PdfProtectionRequest::outsideAscii);
        if (supportedBits == AES_128 && invalidLegacy) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "AES-128 打开密码须为 1 至 32 个可打印 ASCII 字符");
        }
        if (supportedBits == AES_256 && password.getBytes(StandardCharsets.UTF_8).length > MODERN_MAX_BYTES) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "AES-256 打开密码的 UTF-8 长度不能超过 127 字节");
        }
        return new PdfProtectionRequest(PdfCopyService.sourceVersion(request.path("sourceUpdatedAt").asText()), password);
    }

    private static boolean invalidCharacter(int value) {
        return Character.isISOControl(value) || value >= Character.MIN_SURROGATE && value <= Character.MAX_SURROGATE;
    }

    private static boolean outsideAscii(int value) {
        return value < FIRST_ASCII || value > LAST_ASCII;
    }
}
