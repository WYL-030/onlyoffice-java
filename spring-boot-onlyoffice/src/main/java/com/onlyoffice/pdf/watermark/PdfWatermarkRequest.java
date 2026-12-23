package com.onlyoffice.pdf.watermark;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.pdf.copy.PdfCopyPageSelection;
import com.onlyoffice.pdf.copy.PdfCopyService;
import com.onlyoffice.pdf.page.PdfPagePlan;

import java.time.Instant;

/** 文字水印仅接受单行文字、页码范围和固定排版选项。@author WangYunL */
public final class PdfWatermarkRequest {
    private static final int MAX_TEXT = 72;
    private static final int MAX_OPACITY = 100;
    private static final int DIAGONAL = 35;
    private static final float SHARE_ALPHA = 0.18f;
    private static final String CENTER = "center";
    private static final String TILED = "tiled";
    final Instant updatedAt;
    final PdfCopyPageSelection pages;
    final String text;
    final boolean tiled;
    final int angle;
    final float alpha;

    private PdfWatermarkRequest(JsonNode request) {
        updatedAt = PdfCopyService.sourceVersion(request.path("sourceUpdatedAt").asText());
        pages = PdfCopyPageSelection.read(request.path("pages"));
        text = checkedText(request.path("text").isTextual() ? request.path("text").textValue() : "");
        String layout = request.path("layout").asText();
        tiled = TILED.equals(layout);
        if (!tiled && !CENTER.equals(layout)) {
            throw PdfPagePlan.invalid("请选择居中或平铺水印");
        }
        angle = whole(request.path("angle"), "水印方向无效");
        if (angle != 0 && Math.abs(angle) != DIAGONAL) {
            throw PdfPagePlan.invalid("水印方向无效");
        }
        int opacity = whole(request.path("opacity"), "水印不透明度须为 1 至 100 的整数");
        if (opacity < 1 || opacity > MAX_OPACITY) {
            throw PdfPagePlan.invalid("水印不透明度须为 1 至 100 的整数");
        }
        alpha = (float) opacity / MAX_OPACITY;
    }

    private PdfWatermarkRequest(Instant updatedAt, String text) {
        this.updatedAt = updatedAt;
        this.text = checkedText(text);
        pages = PdfCopyPageSelection.all();
        tiled = true;
        angle = DIAGONAL;
        alpha = SHARE_ALPHA;
    }

    /** 分享副本采用固定透明度与全页平铺，普通水印工具可继续自定义。@author WangYunL */
    public static PdfWatermarkRequest forShare(Instant updatedAt, String text) {
        return new PdfWatermarkRequest(updatedAt, text);
    }

    private static String checkedText(String input) {
        String text = input.trim();
        if (text.codePointCount(0, text.length()) > MAX_TEXT || text.codePoints().allMatch(PdfWatermarkRequest::space)
            || text.codePoints().anyMatch(PdfWatermarkRequest::invalidCode)) {
            throw PdfPagePlan.invalid("水印须为 1 至 72 个可显示的单行字符");
        }
        return text;
    }

    static PdfWatermarkRequest read(JsonNode request) {
        return new PdfWatermarkRequest(request);
    }

    private static int whole(JsonNode node, String message) {
        if (!node.isIntegralNumber() || !node.canConvertToInt()) {
            throw PdfPagePlan.invalid(message);
        }
        return node.intValue();
    }

    private static boolean invalidCode(int code) {
        int type = Character.getType(code);
        return Character.isISOControl(code) || type == Character.FORMAT || type == Character.SURROGATE
            || type == Character.LINE_SEPARATOR || type == Character.PARAGRAPH_SEPARATOR;
    }

    private static boolean space(int code) {
        return Character.isWhitespace(code) || Character.isSpaceChar(code);
    }
}
