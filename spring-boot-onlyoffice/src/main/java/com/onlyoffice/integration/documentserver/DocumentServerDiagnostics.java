package com.onlyoffice.integration.documentserver;

import com.onlyoffice.config.OnlyOfficeProperties;
import com.onlyoffice.conversion.ConversionService;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Semaphore;

/** 使用合成样本验证取件、签名转换及中文 PDF 渲染。@author WangYunL */
@Service
class DocumentServerDiagnostics {
    private static final int SOURCE_DOWNLOAD_ERROR = -4;
    private static final int INVALID_TOKEN = -8;
    private static final String SOURCE_UNREACHABLE_STATUS = "source_unreachable";
    private static final String INVALID_TOKEN_STATUS = "invalid_token";
    private final DocumentServerClient client;
    private final OnlyOfficeProperties properties;
    private final ConversionService conversions;
    private final Semaphore probe = new Semaphore(1);

    DocumentServerDiagnostics(DocumentServerClient client, OnlyOfficeProperties properties,
                              ConversionService conversions) {
        this.client = client;
        this.properties = properties;
        this.conversions = conversions;
    }

    Map<String, Object> summary() {
        Map<String, Object> checks = new LinkedHashMap<>();
        checks.put("available", client.available());
        checks.put("browserUrl", OnlyOfficeProperties.base(properties.getDocumentServerUrl()));
        return checks;
    }

    /** 返回通用状态，不向浏览器返回内网回调地址、JWT 或带签名的临时地址。@author WangYunL */
    Map<String, Object> convertProbe() {
        Map<String, Object> checks = new LinkedHashMap<>();
        checks.put("cjkRendering", "not_tested");
        if (!probe.tryAcquire()) {
            checks.put("conversion", "busy");
            return checks;
        }
        try {
            if (!client.available()) {
                checks.put("conversion", "unavailable");
                return checks;
            }
            try (ByteArrayInputStream input = new ByteArrayInputStream(DocumentCjkProbe.word());
                 ConversionService.Result pdf = conversions.previewDocxToPdf("diagnostic.docx", input, null)) {
                checks.put("conversion", "passed");
                checks.put("cjkRendering", inspectCjk(pdf));
            }
        } catch (ResponseStatusException failure) {
            checks.put("conversion", explain(failure.getCause()));
        } catch (IOException | RuntimeException failure) {
            checks.put("conversion", "failed");
        } finally {
            probe.release();
        }
        return checks;
    }

    private String inspectCjk(ConversionService.Result pdf) {
        try {
            return DocumentCjkProbe.inspect(pdf.readBytes());
        } catch (IOException failure) {
            return "unverified";
        }
    }

    /** 只返回公开协议的故障分类，不向页面输出原始异常。@author WangYunL */
    private String explain(Throwable cause) {
        if (cause instanceof DocumentConversionException) {
            int code = ((DocumentConversionException) cause).code();
            if (code == SOURCE_DOWNLOAD_ERROR) {
                return SOURCE_UNREACHABLE_STATUS;
            }
            if (code == INVALID_TOKEN) {
                return INVALID_TOKEN_STATUS;
            }
        }
        return "failed";
    }
}
