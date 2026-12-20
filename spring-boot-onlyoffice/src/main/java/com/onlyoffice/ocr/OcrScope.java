package com.onlyoffice.ocr;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** 小米与 MinerU 的同源接口共用整页、单行识别范围校验。@author WangYunL */
final class OcrScope {
    static final String PAGE = "page";
    private static final String LINE = "line";

    private OcrScope() {
    }

    static boolean isLine(String scope) {
        if (LINE.equals(scope)) {
            return true;
        }
        if (PAGE.equals(scope)) {
            return false;
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择整页或单行识别");
    }
}
