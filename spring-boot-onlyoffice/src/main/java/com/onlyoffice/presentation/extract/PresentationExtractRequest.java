package com.onlyoffice.presentation.extract;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.presentation.slide.PresentationSlideMap;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 校验物理页号并保留提交顺序，不接受重复页或隐式开启备注。
 * @author WangYunL
 * @since 2026-12-20
 */
final class PresentationExtractRequest {
    private static final Pattern REVISION = Pattern.compile("[a-f0-9]{64}");
    final String revision;
    final List<Integer> pages = new ArrayList<>();
    final boolean keepNotes;

    /**
     * 解析选页请求，演示文稿实际页数在读取快照时复核。
     * @param request 请求正文
     * @author WangYunL 2026-12-20
     */
    PresentationExtractRequest(JsonNode request) {
        revision = request.path("revision").asText("");
        JsonNode notes = request.path("keepNotes");
        JsonNode selection = request.path("pages");
        if (!REVISION.matcher(revision).matches() || !notes.isBoolean()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请确认原稿版本和备注选项");
        }
        keepNotes = notes.booleanValue();
        if (!selection.isArray() || selection.isEmpty() || selection.size() > PresentationSlideMap.MAX_SLIDES) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择 1 至 160 张幻灯片");
        }
        for (JsonNode item : selection) {
            boolean integer = item.isIntegralNumber() && item.canConvertToInt();
            if (!integer || item.intValue() < 1 || pages.contains(item.intValue())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "页码应为不重复的正整数");
            }
            pages.add(item.intValue());
        }
    }
}
