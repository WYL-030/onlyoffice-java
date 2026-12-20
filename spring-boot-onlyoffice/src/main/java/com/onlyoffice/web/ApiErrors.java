package com.onlyoffice.web;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.Collections;
import java.util.Map;

/** 统一文件库、编辑器及转换接口的参数与存储错误响应。@author WangYunL */
@RestControllerAdvice(basePackages = "com.onlyoffice")
class ApiErrors {
    private static final Logger LOG = LoggerFactory.getLogger(ApiErrors.class);

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> status(ResponseStatusException error) {
        return message(error.getStatus(), error.getReason());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, String>> invalidJson() {
        return message(HttpStatus.BAD_REQUEST, "请求 JSON 无法解析");
    }

    @ExceptionHandler(MissingServletRequestPartException.class)
    public ResponseEntity<Map<String, String>> missingFile() {
        return message(HttpStatus.BAD_REQUEST, "请求中缺少上传文件");
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<Map<String, String>> uploadTooLarge() {
        return message(HttpStatus.PAYLOAD_TOO_LARGE, "文件超过大小限制");
    }

    @ExceptionHandler(IOException.class)
    public ResponseEntity<Map<String, String>> storageFailure(IOException error) {
        LOG.error("文档存储访问失败", error);
        return message(HttpStatus.INTERNAL_SERVER_ERROR, "文档存储访问失败");
    }

    private ResponseEntity<Map<String, String>> message(HttpStatus status, String text) {
        return ResponseEntity.status(status).body(Collections.singletonMap("message", text));
    }
}
