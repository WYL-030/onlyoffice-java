package com.onlyoffice.pdf.watermark;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.pdf.copy.PdfCopyPageSelection;
import com.onlyoffice.pdf.copy.PdfCopyService;
import com.onlyoffice.pdf.page.PdfPagePlan;

import java.time.Instant;

/** 图片水印使用受限的页面范围、尺寸、透明度和位置。@author WangYunL */
final class PdfImageWatermarkRequest {
    private static final int MIN_SIZE = 10;
    private static final int MAX_SIZE = 60;
    private static final int PERCENT = 100;
    static final String CENTER = "center";
    static final String TOP_RIGHT = "top-right";
    static final String BOTTOM_RIGHT = "bottom-right";
    final Instant updatedAt;
    final PdfCopyPageSelection pages;
    final float size;
    final float alpha;
    final String placement;

    private PdfImageWatermarkRequest(JsonNode settings) {
        updatedAt = PdfCopyService.sourceVersion(settings.path("sourceUpdatedAt").asText());
        pages = PdfCopyPageSelection.read(settings.path("pages"));
        size = percentage(settings.path("size"), MIN_SIZE, MAX_SIZE, "图片水印大小须为 10 至 60 的整数");
        alpha = percentage(settings.path("opacity"), 1, PERCENT, "水印不透明度须为 1 至 100 的整数");
        placement = settings.path("placement").asText();
        if (!CENTER.equals(placement) && !TOP_RIGHT.equals(placement) && !BOTTOM_RIGHT.equals(placement)) {
            throw PdfPagePlan.invalid("请选择有效的图片水印位置");
        }
    }

    static PdfImageWatermarkRequest read(JsonNode settings) {
        return new PdfImageWatermarkRequest(settings);
    }

    private static float percentage(JsonNode field, int minimum, int maximum, String error) {
        if (!field.isIntegralNumber() || !field.canConvertToInt()
                || field.intValue() < minimum || field.intValue() > maximum) {
            throw PdfPagePlan.invalid(error);
        }
        return (float) field.intValue() / PERCENT;
    }
}
