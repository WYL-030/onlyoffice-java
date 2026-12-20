package com.onlyoffice.report;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** 将原签名组件的业务校验错误映射为 HTTP 400。@author WangYunL */
final class ServiceException extends ResponseStatusException {
    ServiceException(String message) {
        super(HttpStatus.BAD_REQUEST, message);
    }
}
