package com.onlyoffice.document.share;

import org.springframework.core.io.FileSystemResource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/** 公开页面只通过请求头提交分享凭证，接口响应不含源文件 ID、账户或内部地址。@author WangYunL */
@RestController
@RequestMapping("/api/public/document-share")
class PublicDocumentShareController {
    private static final String TOKEN_HEADER = "X-Share-Token";
    private final DocumentShareService shares;
    private final DocumentShareArtifacts artifacts;

    PublicDocumentShareController(DocumentShareService shares, DocumentShareArtifacts artifacts) {
        this.shares = shares;
        this.artifacts = artifacts;
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> metadata(@RequestHeader(value = TOKEN_HEADER, required = false) String token,
            @RequestHeader(value = DocumentShareAccessCode.HEADER, required = false) String accessCode)
        throws IOException {
        DocumentShareStore.Entry entry = shares.active(token, accessCode);
        Map<String, Object> body = new LinkedHashMap<>(3);
        body.put("name", pdfName(entry.getName()));
        body.put("expiresAt", entry.getExpiresAt());
        body.put("downloadAllowed", entry.isDownloadAllowed());
        return response().body(body);
    }

    @GetMapping("/pdf")
    public ResponseEntity<FileSystemResource> preview(@RequestHeader(value = TOKEN_HEADER, required = false) String token,
            @RequestHeader(value = DocumentShareAccessCode.HEADER, required = false) String accessCode)
        throws IOException {
        return pdf(shares.active(token, accessCode), false);
    }

    @GetMapping("/download")
    public ResponseEntity<FileSystemResource> download(@RequestHeader(value = TOKEN_HEADER, required = false) String token,
            @RequestHeader(value = DocumentShareAccessCode.HEADER, required = false) String accessCode)
        throws IOException {
        DocumentShareStore.Entry entry = shares.active(token, accessCode);
        if (!entry.isDownloadAllowed()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "此链接仅允许在线查看");
        }
        return pdf(entry, true);
    }

    private ResponseEntity<FileSystemResource> pdf(DocumentShareStore.Entry entry, boolean download) {
        ContentDisposition.Builder mode = download ? ContentDisposition.attachment() : ContentDisposition.inline();
        return response().contentType(MediaType.APPLICATION_PDF)
            .header(HttpHeaders.CONTENT_DISPOSITION, mode.filename(pdfName(entry.getName()), StandardCharsets.UTF_8).build().toString())
            .body(new FileSystemResource(artifacts.path(entry.getId())));
    }

    private ResponseEntity.BodyBuilder response() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("Referrer-Policy", "no-referrer")
            .header("X-Robots-Tag", "noindex, nofollow").header("X-Content-Type-Options", "nosniff");
    }

    private static String pdfName(String source) {
        return source.substring(0, source.lastIndexOf('.')) + ".pdf";
    }
}
