package com.onlyoffice.presentation.playback;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.presentation.slide.PresentationDrawingText;
import com.onlyoffice.presentation.slide.PresentationSlideMap;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;

/** 新建放映序列保留操作者选择的页序及重复页。@author WangYunL */
final class PresentationCustomSequence {
    private static final int MAX_NAME = 80;
    final String name;
    final List<Integer> pages;

    private PresentationCustomSequence(String name, List<Integer> pages) {
        this.name = name;
        this.pages = pages;
    }

    static PresentationCustomSequence read(JsonNode node) {
        JsonNode name = node.path("name");
        JsonNode pages = node.path("pages");
        String title = name.asText("").trim();
        if (!name.isTextual() || PresentationDrawingText.blank(title) || title.length() > MAX_NAME
            || title.codePoints().anyMatch(PresentationCustomSequence::invalidCharacter)) {
            throw invalid("请输入 1 至 80 个字符的自定义放映名称");
        }
        if (!pages.isArray() || pages.isEmpty() || pages.size() > PresentationSlideMap.MAX_SLIDES) {
            throw invalid("请选择 1 至 160 个自定义放映位置");
        }
        List<Integer> order = new ArrayList<>(pages.size());
        for (JsonNode entry : pages) {
            if (!entry.isIntegralNumber() || !entry.canConvertToInt() || entry.intValue() <= 0) {
                throw invalid("放映顺序中的页码须为正整数");
            }
            order.add(entry.intValue());
        }
        return new PresentationCustomSequence(title, order);
    }

    private static boolean invalidCharacter(int value) {
        return Character.isISOControl(value) || value == 0xfffe || value == 0xffff
            || Character.getType(value) == Character.SURROGATE;
    }

    static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
