package com.onlyoffice.web;

import org.springframework.core.io.FileSystemResource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 统一文档库下载、编辑器取件和转换取件的文件响应。
 *
 * @author WangYunL
 */
public final class DownloadResponses {
    private DownloadResponses() {
    }

    /** 以文件资源流式响应，保留 UTF-8 文件名和大小。@author WangYunL */
    public static ResponseEntity<FileSystemResource> attachment(String name, String mediaType, Path path)
        throws IOException {
        String disposition = ContentDisposition.attachment().filename(name, StandardCharsets.UTF_8).build().toString();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .header(HttpHeaders.CONTENT_DISPOSITION, disposition)
            .header("X-Content-Type-Options", "nosniff")
            .contentType(MediaType.parseMediaType(mediaType))
            .contentLength(Files.size(path))
            .body(new FileSystemResource(path));
    }

    /** 在调用方持有临时附件时直接传输，同步返回后可立即删除文件。@author WangYunL */
    public static void sendAttachment(HttpServletResponse response, String name, String mediaType, Path path)
        throws IOException {
        attachment(name, mediaType, path).getHeaders().forEach((header, values) -> {
            for (String value : values) {
                response.addHeader(header, value);
            }
        });
        Files.copy(path, response.getOutputStream());
    }
}
