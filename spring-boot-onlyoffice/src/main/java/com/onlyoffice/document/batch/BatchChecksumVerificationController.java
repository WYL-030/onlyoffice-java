package com.onlyoffice.document.batch;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.io.InputStream;
import javax.servlet.http.HttpServletRequest;

/** 临时校验接收方的 ZIP，返回条目核对结果并保留原文件库。@author WangYunL */
@RestController
@RequestMapping("/api/documents/verify-zip-checksums")
final class BatchChecksumVerificationController {
    private final BatchChecksumVerifier verifier;

    BatchChecksumVerificationController(BatchChecksumVerifier verifier) {
        this.verifier = verifier;
    }

    @PostMapping(consumes = "application/zip")
    ResponseEntity<BatchChecksumVerifier.Verification> verify(HttpServletRequest request) throws IOException {
        try (InputStream input = request.getInputStream()) {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(verifier.verify(input, request.getContentLengthLong()));
        }
    }
}
