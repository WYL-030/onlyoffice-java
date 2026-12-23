package com.onlyoffice.workbook.comparison.record;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** 编号问题沿用原有错误文本，同时提供可定位的单元格。@author WangYunL */
final class WorkbookRecordProblemException extends ResponseStatusException {
    final String address;
    final String previousAddress;

    WorkbookRecordProblemException(String message, String address, String previousAddress) {
        super(HttpStatus.UNPROCESSABLE_ENTITY, message);
        this.address = address;
        this.previousAddress = previousAddress;
    }
}
