package com.onlyoffice.pdf.layout;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.pdf.copy.PdfCopyPageSelection;
import com.onlyoffice.pdf.copy.PdfCopyService;
import com.onlyoffice.pdf.page.PdfPagePlan;

import java.time.Instant;

/** 裁剪只接收页面范围及四边去除比例，所有比例以原可视区域为基准。@author WangYunL */
final class PdfCropRequest {
    final Instant updatedAt;
    final PdfCopyPageSelection pages;
    final float left;
    final float top;
    final float right;
    final float bottom;

    private PdfCropRequest(Instant updatedAt, PdfCopyPageSelection pages, JsonNode margins) {
        this.updatedAt = updatedAt;
        this.pages = pages;
        left = fraction(margins.path("left"));
        top = fraction(margins.path("top"));
        right = fraction(margins.path("right"));
        bottom = fraction(margins.path("bottom"));
        if (left + right >= 1 || top + bottom >= 1) {
            throw PdfPagePlan.invalid("裁剪边距须保留有效的页面区域");
        }
        if (left + top + right + bottom == 0) {
            throw PdfPagePlan.invalid("请先设置要裁剪的页边");
        }
    }

    static PdfCropRequest read(JsonNode request) {
        return new PdfCropRequest(PdfCopyService.sourceVersion(request.path("sourceUpdatedAt").asText()),
            PdfCopyPageSelection.read(request.path("pages")), request.path("margins"));
    }

    private static float fraction(JsonNode node) {
        double amount = node.asDouble(Double.NaN);
        if (!node.isNumber() || !Double.isFinite(amount) || amount < 0 || amount >= 1) {
            throw PdfPagePlan.invalid("裁剪边距比例须大于等于 0 且小于 1");
        }
        return (float) amount;
    }
}
