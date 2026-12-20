package com.onlyoffice.report;

/** 保留原系统的 Word 人员签名图片标记，兼容已有签名模板。@author WangYunL */
final class ReportSignatureFieldPolicy {
    private ReportSignatureFieldPolicy() { }

    static String personSignaturePictureName(String key) {
        return "report-person-signature:" + key;
    }
}
