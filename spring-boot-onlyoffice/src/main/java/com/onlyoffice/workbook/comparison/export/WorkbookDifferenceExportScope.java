package com.onlyoffice.workbook.comparison.export;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** 保存导出时的页面条件说明，只有服务端校验的明细索引决定输出范围。@author WangYunL */
public final class WorkbookDifferenceExportScope {
    private static final int MAX_VALUE_LENGTH = 512;
    private static final String CHECKED = "checked";
    private static final String FILTERED = "filtered";
    private static final String[] FILTER_NAMES = {"工作表", "差异类型", "排序", "查找差异", "查找范围", "区域筛选", "字段分组", "列分组", "数值差额"};
    final String label;
    final Map<String, String> filters;

    private WorkbookDifferenceExportScope(String label, Map<String, String> filters) {
        this.label = label;
        this.filters = Collections.unmodifiableMap(filters);
    }

    public static WorkbookDifferenceExportScope read(JsonNode node, boolean hasSelection) {
        if (node.isMissingNode()) {
            return new WorkbookDifferenceExportScope(hasSelection ? "指定差异" : "全部差异", Collections.emptyMap());
        }
        String type = node.path("type").asText();
        JsonNode filters = node.path("filters");
        if (!hasSelection || !node.isObject()) {
            throw invalid();
        }
        if (CHECKED.equals(type) && filters.isMissingNode()) {
            return new WorkbookDifferenceExportScope("已勾选差异", Collections.singletonMap("排序", "原清单顺序"));
        }
        if (!FILTERED.equals(type) || !filters.isObject() || filters.size() > FILTER_NAMES.length) {
            throw invalid();
        }
        Map<String, String> ordered = new LinkedHashMap<>();
        for (String key : FILTER_NAMES) {
            JsonNode value = filters.get(key);
            if (value != null) {
                if (!value.isTextual() || value.textValue().length() > MAX_VALUE_LENGTH || value.textValue().trim().isEmpty()) {
                    throw invalid();
                }
                ordered.put(key, value.textValue());
            }
        }
        if (ordered.size() != filters.size()) {
            throw invalid();
        }
        return new WorkbookDifferenceExportScope("当前筛选结果", ordered);
    }

    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "导出条件说明无效，请重新选择差异");
    }
}
