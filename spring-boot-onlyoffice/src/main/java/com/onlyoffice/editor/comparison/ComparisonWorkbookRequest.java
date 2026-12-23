package com.onlyoffice.editor.comparison;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashSet;
import java.util.Set;

/** 校验核对表选择和导出选项，客户端只提交编号和范围说明。@author WangYunL */
final class ComparisonWorkbookRequest {
    private static final int MAX_ID_LENGTH = 80;
    private static final int MAX_FILTER_LENGTH = 700;
    final Set<String> ids;
    final boolean selectedOnly;
    final boolean includeReview;
    final boolean includeNotes;
    final String filters;
    final JsonNode search;

    ComparisonWorkbookRequest(JsonNode request, int available) {
        JsonNode values = request.path("changeIds");
        if (!values.isArray() || values.isEmpty() || values.size() > available) {
            throw invalidSelection();
        }
        ids = new HashSet<>(values.size());
        for (JsonNode value : values) {
            String id = value.isTextual() ? value.textValue() : "";
            boolean validLength = !id.isEmpty() && id.length() <= MAX_ID_LENGTH;
            if (!validLength || !ids.add(id)) {
                throw invalidSelection();
            }
        }
        selectedOnly = flag(request.path("selectedOnly"));
        includeReview = flag(request.path("includeReview"));
        includeNotes = flag(request.path("includeNotes"));
        JsonNode description = request.path("filters");
        if (description.isMissingNode()) {
            filters = "";
        } else if (description.isTextual() && description.textValue().length() <= MAX_FILTER_LENGTH) {
            filters = description.textValue().trim();
        } else {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "筛选说明须为不超过 700 个字符的文字");
        }
        search = request.path("search");
        if (!search.isMissingNode() && !search.isObject()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "命中片段的查找条件无效");
        }
    }

    private static boolean flag(JsonNode value) {
        if (!value.isMissingNode() && !value.isBoolean()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "核对表选项必须为布尔值");
        }
        return value.asBoolean(false);
    }

    static ResponseStatusException invalidSelection() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "所选编号缺失、重复或不属于此比较清单");
    }
}
