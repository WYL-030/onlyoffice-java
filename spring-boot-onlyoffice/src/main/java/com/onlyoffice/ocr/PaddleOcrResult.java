package com.onlyoffice.ocr;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

/** 将 PaddleOCR 的逐行文字和四点坐标转为工作台的文本与矩形行框。@author WangYunL */
final class PaddleOcrResult {
    private static final int BOX_POINTS = 4;
    public final String text;
    public final List<Line> lines;

    private PaddleOcrResult(List<Line> lines) {
        this.lines = Collections.unmodifiableList(lines);
        this.text = lines.stream().map(line -> line.text).collect(Collectors.joining("\n"));
    }

    /** 单张 PNG 对应一页，按原顺序配对识别文字与所属多边形。@author WangYunL */
    static PaddleOcrResult read(JsonNode response, int width, int height) {
        JsonNode pages = response.path("result").path("ocrResults");
        if (!pages.isArray() || pages.size() != 1) {
            throw invalidResponse();
        }
        JsonNode page = pages.get(0).path("prunedResult");
        JsonNode texts = page.path("rec_texts");
        JsonNode polygons = page.path("rec_polys");
        if (!texts.isArray() || !polygons.isArray() || texts.size() != polygons.size()) {
            throw invalidResponse();
        }
        List<Line> lines = new ArrayList<>(texts.size());
        for (int i = 0; i < texts.size(); i++) {
            JsonNode value = texts.get(i);
            if (!value.isTextual()) {
                throw invalidResponse();
            }
            String text = OcrLineText.read(value.textValue());
            if (!text.isEmpty()) {
                Line line = box(text, polygons.get(i), width, height);
                if (line != null) {
                    lines.add(line);
                }
            }
        }
        return new PaddleOcrResult(lines);
    }

    private static Line box(String text, JsonNode polygon, int width, int height) {
        if (!polygon.isArray() || polygon.size() != BOX_POINTS) {
            throw invalidResponse();
        }
        double x0 = 1;
        double y0 = 1;
        double x1 = 0;
        double y1 = 0;
        for (JsonNode point : polygon) {
            if (!point.isArray() || point.size() != 2) {
                throw invalidResponse();
            }
            double x = proportion(point.get(0), width);
            double y = proportion(point.get(1), height);
            x0 = Math.min(x0, x);
            x1 = Math.max(x1, x);
            y0 = Math.min(y0, y);
            y1 = Math.max(y1, y);
        }
        return x1 > x0 && y1 > y0 ? new Line(text, x0, y0, x1, y1) : null;
    }

    private static double proportion(JsonNode value, int edge) {
        if (!value.isNumber() || !Double.isFinite(value.doubleValue())) {
            throw invalidResponse();
        }
        return Math.max(0, Math.min(1, value.doubleValue() / edge));
    }

    static ResponseStatusException invalidResponse() {
        return new ResponseStatusException(HttpStatus.BAD_GATEWAY, "PaddleOCR 服务返回了无效的识别结果");
    }

    /** 使用左上角原点，四个坐标均以页面宽高的比例表示。@author WangYunL */
    static final class Line {
        public final String text;
        public final double x0;
        public final double y0;
        public final double x1;
        public final double y1;

        private Line(String text, double x0, double y0, double x1, double y1) {
            this.text = text;
            this.x0 = x0;
            this.y0 = y0;
            this.x1 = x1;
            this.y1 = y1;
        }
    }
}
