package com.onlyoffice.document.share;

import com.onlyoffice.document.storage.DocumentDigest;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.regex.Pattern;

/** 分享口令由独立随机字节生成，数据库仅保存高熵口令的摘要。@author WangYunL */
final class DocumentShareAccessCode {
    static final String HEADER = "X-Share-Code";
    private static final int ENTROPY_BYTES = 12;
    private static final Pattern FORMAT = Pattern.compile("[A-Za-z0-9_-]{16}");

    private DocumentShareAccessCode() {
    }

    static String generate(SecureRandom random) {
        byte[] bytes = new byte[ENTROPY_BYTES];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** 只有有效链接才进入口令判断，所有访问端点使用同样的验证。@author WangYunL */
    static void require(String expected, String supplied) {
        if (expected == null) {
            return;
        }
        if (supplied == null || !FORMAT.matcher(supplied).matches()) {
            throw required();
        }
        byte[] actual = DocumentDigest.sha256(supplied).getBytes(StandardCharsets.US_ASCII);
        if (!MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII), actual)) {
            throw required();
        }
    }

    private static ResponseStatusException required() {
        return new ResponseStatusException(HttpStatus.PRECONDITION_FAILED, "请输入正确的访问口令");
    }
}
