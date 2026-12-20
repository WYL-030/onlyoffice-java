package com.onlyoffice.integration.documentserver;

import java.io.IOException;

/** 保留转换服务的标准错误码，诊断接口据此提示具体故障环节。@author WangYunL */
class DocumentConversionException extends IOException {
    private static final long serialVersionUID = 1L;
    private final int code;

    DocumentConversionException(int code) {
        super("Document Server 转换错误 " + code);
        this.code = code;
    }

    int code() { return code; }
}
