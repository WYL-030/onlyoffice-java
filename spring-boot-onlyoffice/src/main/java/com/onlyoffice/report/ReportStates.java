package com.onlyoffice.report;

/** 本地复核流程及原文档保存状态。@author WangYunL */
final class ReportStates {
    static final String DRAFT = "draft";
    static final String WRITING = "writing";
    static final String UPLOADED = "uploaded";
    static final String PENDING = "pending";
    static final String PASSED = "passed";
    static final String REJECTED = "rejected";
    static final String WITHDRAWN = "withdrawn";
    static final String ORDINARY = "ordinary";
    static final String NGS = "ngs";
    static final String DOCX = "docx";
    static final String PDF = "pdf";
    static final String EDITOR_SAVED = "SAVED";
    static final String EDITOR_NO_CHANGES = "NO_CHANGES";
    static final String EDITOR_UNCHANGED = "UNCHANGED";

    private ReportStates() { }
}
