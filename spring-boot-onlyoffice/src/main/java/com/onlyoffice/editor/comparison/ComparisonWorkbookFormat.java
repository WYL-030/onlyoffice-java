package com.onlyoffice.editor.comparison;

/** 核对表读写共用的字段名及离线结论。@author WangYunL */
final class ComparisonWorkbookFormat {
    static final String DETAILS = "差异清单";
    static final String ORDINAL = "原序号";
    static final String DECISION = "离线结论";
    static final String OPINION = "离线意见";
    static final String CHANGE_ID = "差异标识";
    static final String FINGERPRINT = "导入依据-v1";
    static final String CONFIRMED = "已确认";
    static final String FOLLOW_UP = "需跟进";
    static final String PENDING = "待补充";
    static final int MAX_NOTES = 1000;
    static final int MAX_ROWS = 10000;

    private ComparisonWorkbookFormat() {
    }

    static boolean validDecision(String value) {
        return value.isEmpty() || CONFIRMED.equals(value) || FOLLOW_UP.equals(value) || PENDING.equals(value);
    }
}
