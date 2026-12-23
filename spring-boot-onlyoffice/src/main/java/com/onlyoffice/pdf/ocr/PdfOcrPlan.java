package com.onlyoffice.pdf.ocr;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.storage.BlankOfficeFiles;
import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.document.storage.LocalDocumentStore;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** 只接受原始页码和归一化文字行，拒绝客户端提供 PDF 指令或任意嵌入对象。@author WangYunL */
final class PdfOcrPlan {
    static final int MAX_SELECTED_PAGES = 30;
    private static final int MAX_SOURCE_PAGES = 300;
    private static final int MAX_LINE_COUNT = 6000;
    private static final int MAX_LINE_TEXT = 1000;
    private static final int MAX_TEXT = 160000;
    private static final double MIN_BOX = 0.00001;
    private static final Pattern SHA = Pattern.compile("[0-9a-f]{64}");
    final String operation;
    final String digest;
    final String name;
    final List<Page> pages;

    private PdfOcrPlan(String operation, String digest, String name, List<Page> pages) {
        this.operation = operation;
        this.digest = digest;
        this.name = name;
        this.pages = pages;
    }

    static PdfOcrPlan read(JsonNode request) {
        String operation = request.path("operationId").asText();
        String digest = request.path("sourceDigest").asText();
        if (!LocalDocumentStore.validId(operation) || !SHA.matcher(digest).matches()) {
            throw invalid("请先读取待识别的 PDF");
        }
        String name = BlankOfficeFiles.fileName(request.path("name").asText(), DocumentFormat.PDF);
        List<Page> pages = pages(request.path("pages"));
        return new PdfOcrPlan(operation, digest, name, pages);
    }

    private static List<Page> pages(JsonNode source) {
        if (!source.isArray() || source.isEmpty() || source.size() > MAX_SELECTED_PAGES) {
            throw invalid("每次需提供 1 至 30 页的识别结果");
        }
        List<Page> pages = new ArrayList<>(source.size());
        Set<Integer> seen = new HashSet<>(MAX_SELECTED_PAGES);
        int totalLines = 0;
        int totalText = 0;
        for (JsonNode node : source) {
            int index = node.path("number").intValue();
            if (!node.path("number").isIntegralNumber() || !node.path("number").canConvertToInt() || invalidPage(index, seen)) {
                throw invalid("识别结果中存在无效或重复页码");
            }
            JsonNode lines = node.path("lines");
            if (!lines.isArray() || lines.isEmpty() || lines.size() > MAX_LINE_COUNT - totalLines) {
                throw invalid("识别文字行为空或超过容量");
            }
            totalLines += lines.size();
            List<Line> content = new ArrayList<>(lines.size());
            for (JsonNode item : lines) {
                Line line = line(item);
                totalText += line.text.length();
                if (totalText > MAX_TEXT) {
                    throw invalid("识别文字超过容量，请缩小页码范围");
                }
                content.add(line);
            }
            pages.add(new Page(index, content));
        }
        return pages;
    }

    private static boolean invalidPage(int index, Set<Integer> seen) {
        return index < 1 || index > MAX_SOURCE_PAGES || !seen.add(index);
    }

    private static Line line(JsonNode node) {
        JsonNode value = node.path("text");
        String text = value.isTextual() ? value.textValue().trim() : "";
        if (text.isEmpty() || text.length() > MAX_LINE_TEXT || text.codePoints().anyMatch(PdfOcrPlan::invalidCodePoint)) {
            throw invalid("识别行的文字为空或包含不支持的字符");
        }
        double x0 = coordinate(node.path("x0"));
        double x1 = coordinate(node.path("x1"));
        double y0 = coordinate(node.path("y0"));
        double y1 = coordinate(node.path("y1"));
        if (x1 - x0 < MIN_BOX || y1 - y0 < MIN_BOX) {
            throw invalid("识别行的区域大小无效");
        }
        return new Line(text, (float) x0, (float) (1 - y1), (float) (x1 - x0), (float) (y1 - y0));
    }

    private static boolean invalidCodePoint(int code) {
        return Character.isISOControl(code) || code >= Character.MIN_SURROGATE && code <= Character.MAX_SURROGATE;
    }

    private static double coordinate(JsonNode node) {
        double value = node.asDouble(Double.NaN);
        if (!node.isNumber() || !Double.isFinite(value) || value < 0 || value > 1) {
            throw invalid("识别位置超出页面范围");
        }
        return value;
    }

    private static ResponseStatusException invalid(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }

    /** 页码为 PDF 的原始起始序号。@author WangYunL */
    static final class Page {
        final int number;
        final List<Line> lines;

        Page(int number, List<Line> lines) {
            this.number = number;
            this.lines = lines;
        }
    }

    /** 坐标按正向阅读页归一化，y 对应以左下为原点的文字区域。@author WangYunL */
    static final class Line {
        final String text;
        final float x;
        final float y;
        final float width;
        final float height;

        Line(String text, float x, float y, float width, float height) {
            this.text = text;
            this.x = x;
            this.y = y;
            this.width = width;
            this.height = height;
        }
    }
}
