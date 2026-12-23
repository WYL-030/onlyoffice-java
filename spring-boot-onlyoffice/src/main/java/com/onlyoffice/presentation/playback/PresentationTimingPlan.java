package com.onlyoffice.presentation.playback;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.presentation.slide.PresentationSlideMap;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/** 校验按物理页修改的点击换片和自动延迟。@author WangYunL */
public final class PresentationTimingPlan {
    private static final Pattern REVISION = Pattern.compile("[0-9a-f]{64}");
    private static final long MAX_DELAY = 0xffffffffL;
    final String revision;
    final Map<Integer, Setting> changes;

    private PresentationTimingPlan(String revision, Map<Integer, Setting> changes) {
        this.revision = revision;
        this.changes = changes;
    }

    public static PresentationTimingPlan read(JsonNode request) {
        String revision = request.path("revision").asText("");
        JsonNode selection = request.path("changes");
        if (!REVISION.matcher(revision).matches() || !selection.isArray() || selection.isEmpty()
            || selection.size() > PresentationSlideMap.MAX_SLIDES) {
            throw invalid();
        }
        Map<Integer, Setting> result = new LinkedHashMap<>(selection.size());
        for (JsonNode value : selection) {
            int page = page(value.path("page"));
            JsonNode click = value.path("onClick");
            if (!click.isBoolean()) {
                throw invalid();
            }
            Setting setting = new Setting(click.booleanValue(), delay(value.path("advanceAfter")));
            if (result.putIfAbsent(page, setting) != null) {
                throw invalid();
            }
        }
        return new PresentationTimingPlan(revision, result);
    }

    private static int page(JsonNode number) {
        int value = number.asInt(0);
        if (!number.isIntegralNumber() || !number.canConvertToInt() || value < 1 || value > PresentationSlideMap.MAX_SLIDES) {
            throw invalid();
        }
        return value;
    }

    private static Long delay(JsonNode number) {
        if (number.isNull()) {
            return null;
        }
        long value = number.asLong(-1);
        if (!number.isIntegralNumber() || !number.canConvertToLong() || value < 0 || value > MAX_DELAY) {
            throw invalid();
        }
        return value;
    }

    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择不重复的原始幻灯片，并填写有效的换片方式和毫秒延迟");
    }

    /** 空延迟表示交付文件中取消计时换片。@author WangYunL */
    static final class Setting {
        final boolean click;
        final Long delay;

        private Setting(boolean click, Long delay) {
            this.click = click;
            this.delay = delay;
        }
    }
}
