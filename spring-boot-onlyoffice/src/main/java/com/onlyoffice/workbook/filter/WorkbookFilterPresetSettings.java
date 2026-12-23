package com.onlyoffice.workbook.filter;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** 只接收筛选预设约定的字段，实际应用时由对照页按当前工作簿解析。@author WangYunL */
final class WorkbookFilterPresetSettings {
    private static final int MAX_BYTES = 64 * 1024;
    private static final int MAX_CONDITION_LENGTH = 40;
    private static final String VERSION = "version";
    private static final String FILTER_MEMBER = "filters";
    private static final String SEARCH_SCOPE = "searchScope";
    private static final String[] FILTERS = {"sheet", "kind", "order", "query", "area", "numeric", "group"};

    private WorkbookFilterPresetSettings() {
    }

    static String read(JsonNode preset) {
        JsonNode filters = preset.path(FILTER_MEMBER);
        JsonNode version = preset.path(VERSION);
        if (!exactFields(preset, VERSION, FILTER_MEMBER) || !version.isIntegralNumber()
            || !version.canConvertToInt() || version.intValue() != 1
            || !validFilterFields(filters)
            || !text(filters.path("kind"), 48) || !filters.path("kind").textValue().matches("[a-z-]*")
            || !choice(filters.path("order"), "source", "absolute", "descending", "ascending")
            || !text(filters.path("query"), 200)
            || !sheet(filters.path("sheet")) || !area(filters.path("area"))
            || !numeric(filters.path("numeric")) || !group(filters.path("group"))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "筛选预设配置无效");
        }
        String settings = preset.toString();
        if (settings.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "筛选预设超过 64 KB");
        }
        return settings;
    }

    /** 新版可选范围字段，旧 JSON 的字段约束继续适用。@author WangYunL */
    private static boolean validFilterFields(JsonNode filters) {
        if (!filters.has(SEARCH_SCOPE)) {
            return exactFields(filters, FILTERS);
        }
        return filters.isObject() && filters.size() == FILTERS.length + 1 && Arrays.stream(FILTERS).allMatch(filters::has)
            && choice(filters.path(SEARCH_SCOPE), "all", "content", "formula", "location", "record");
    }

    private static boolean sheet(JsonNode node) {
        return node.isNull() || (exactFields(node, "workbookScope", "original", "revised")
            && node.path("workbookScope").isBoolean() && sheetName(node.path("original")) && sheetName(node.path("revised"))
            && node.path("workbookScope").booleanValue() == (node.path("original").isNull() && node.path("revised").isNull()));
    }

    private static boolean sheetName(JsonNode node) {
        return node.isNull() || (text(node, 31) && !node.textValue().isEmpty());
    }

    private static boolean area(JsonNode node) {
        return node.isNull() || (exactFields(node, "label", "side") && text(node.path("label"), MAX_CONDITION_LENGTH)
            && !node.path("label").textValue().trim().isEmpty() && choice(node.path("side"), "either", "original", "revised"));
    }

    private static boolean numeric(JsonNode node) {
        return node.isNull() || (exactFields(node, "label", "direction", "unit") && nonnegative(node.path("label"))
            && choice(node.path("direction"), "either", "increase", "decrease") && choice(node.path("unit"), "value", "percent"));
    }

    private static boolean nonnegative(JsonNode node) {
        if (!text(node, MAX_CONDITION_LENGTH)) {
            return false;
        }
        String label = node.textValue().trim();
        return label.matches("[+-]?(?:[0-9]+(?:\\.[0-9]+)?|\\.[0-9]+)") && new BigDecimal(label).signum() >= 0;
    }

    private static boolean group(JsonNode node) {
        return node.isNull() || (exactFields(node, "key", "recordMode") && text(node.path("key"), 32773)
            && !node.path("key").textValue().isEmpty() && node.path("recordMode").isBoolean());
    }

    private static boolean exactFields(JsonNode node, String... fields) {
        return node.isObject() && node.size() == fields.length && Arrays.stream(fields).allMatch(node::has);
    }

    private static boolean text(JsonNode node, int maxLength) {
        return node.isTextual() && node.textValue().length() <= maxLength;
    }

    private static boolean choice(JsonNode node, String... choices) {
        return node.isTextual() && Arrays.asList(choices).contains(node.textValue());
    }
}
