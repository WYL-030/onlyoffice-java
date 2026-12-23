package com.onlyoffice.presentation.handout;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.presentation.slide.PresentationSlideMap;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/** 校验讲义的连续范围和指定页集合，输出原稿顺序。@author WangYunL */
final class PresentationHandoutSelection {
    private final int first;
    private final int last;
    private final List<Integer> selected;

    private PresentationHandoutSelection(int first, int last, List<Integer> selected) {
        this.first = first;
        this.last = last;
        this.selected = selected;
    }

    static PresentationHandoutSelection read(JsonNode options) {
        JsonNode pages = options.path("pages");
        int first = page(options.path("first"), 0);
        int last = page(options.path("last"), 0);
        if (pages.isMissingNode()) {
            if (last > 0 && last < first) {
                throw invalid("结束页应大于或等于开始页");
            }
            return new PresentationHandoutSelection(Math.max(1, first), last, null);
        }
        if (first != 0 || last != 0) {
            throw invalid("指定页不能与开始页或结束页同时使用");
        }
        if (!pages.isArray() || pages.isEmpty() || pages.size() > PresentationSlideMap.MAX_SLIDES) {
            throw invalid("请选择 1 至 " + PresentationSlideMap.MAX_SLIDES + " 张幻灯片");
        }
        Set<Integer> ordered = new TreeSet<>();
        for (JsonNode value : pages) {
            ordered.add(positivePage(value));
        }
        List<Integer> selected = new ArrayList<>(ordered);
        return new PresentationHandoutSelection(selected.get(0), selected.get(selected.size() - 1), selected);
    }

    List<Integer> numbers(int count) {
        int end = last == 0 ? count : last;
        if (first > count || end > count) {
            throw invalid("页码超出原始幻灯片的 1 至 " + count + " 张范围");
        }
        if (selected != null) {
            return selected;
        }
        List<Integer> numbers = new ArrayList<>(end - first + 1);
        for (int number = first; number <= end; number++) {
            numbers.add(number);
        }
        return numbers;
    }

    private static int page(JsonNode node, int fallback) {
        return node.isNull() || node.isMissingNode() ? fallback : positivePage(node);
    }

    private static int positivePage(JsonNode node) {
        if (!node.isIntegralNumber() || !node.canConvertToInt() || node.intValue() < 1) {
            throw invalid("原始幻灯片页码须为正整数");
        }
        return node.intValue();
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
