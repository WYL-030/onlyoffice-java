package com.onlyoffice.presentation.slide;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/** 保存每张原始幻灯片目标显隐状态和核对时的版本。@author WangYunL */
final class PresentationVisibilityPlan {
    private static final Pattern REVISION = Pattern.compile("[0-9a-f]{64}");
    final String revision;
    final Map<Integer, Boolean> changes;

    private PresentationVisibilityPlan(String revision, Map<Integer, Boolean> changes) {
        this.revision = revision;
        this.changes = changes;
    }

    static PresentationVisibilityPlan read(JsonNode request) {
        String revision = request.path("revision").asText("");
        if (!REVISION.matcher(revision).matches()) {
            throw invalid("请重新读取放映前检查");
        }
        JsonNode entries = request.path("changes");
        if (!entries.isArray() || entries.isEmpty() || entries.size() > PresentationSlideMap.MAX_SLIDES) {
            throw invalid("请至少调整一张幻灯片的放映状态");
        }
        Map<Integer, Boolean> changes = new LinkedHashMap<>(entries.size());
        for (JsonNode entry : entries) {
            JsonNode number = entry.path("page");
            JsonNode hidden = entry.path("hidden");
            int page = number.asInt(0);
            if (!number.isIntegralNumber() || !number.canConvertToInt() || page < 1 || page > PresentationSlideMap.MAX_SLIDES) {
                throw invalid("请选择有效的原始幻灯片编号");
            }
            if (!hidden.isBoolean() || changes.putIfAbsent(page, hidden.booleanValue()) != null) {
                throw invalid("幻灯片编号重复或显隐选项无效");
            }
        }
        return new PresentationVisibilityPlan(revision, changes);
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
