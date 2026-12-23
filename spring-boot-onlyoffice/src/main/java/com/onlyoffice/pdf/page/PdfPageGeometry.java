package com.onlyoffice.pdf.page;

import com.fasterxml.jackson.annotation.JsonIgnore;

import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.util.Matrix;

import java.awt.geom.Point2D;

/** PDF 裁切后可见页的尺寸及与实际页面坐标之间的转换。@author WangYunL */
public final class PdfPageGeometry {
    private static final int ROTATE_RIGHT = 90;
    private static final int ROTATE_HALF = 180;
    private static final int ROTATE_LEFT = 270;
    /** 页面可视区域宽度，仅供内部处理，不写入 JSON。@author WangYunL 2026-12-23 */
    @JsonIgnore
    public final float width;
    @JsonIgnore
    public final float height;
    @JsonIgnore
    public final Matrix toPage;

    public PdfPageGeometry(PDPage page) {
        this(page, 0);
    }

    /** 合并设置的追加旋转与源页本身的旋转使用同一可视坐标模型。@author WangYunL */
    PdfPageGeometry(PDPage page, int clockwise) {
        PDRectangle box = page.getCropBox();
        int rotation = (page.getRotation() + clockwise) % PdfPagePlan.FULL_TURN;
        boolean swapsSides = rotation == ROTATE_RIGHT || rotation == ROTATE_LEFT;
        width = swapsSides ? box.getHeight() : box.getWidth();
        height = swapsSides ? box.getWidth() : box.getHeight();
        toPage = viewToPage(box, rotation);
    }

    public boolean valid() {
        return Float.isFinite(width) && Float.isFinite(height) && width > 0 && height > 0;
    }

    /** 将阅读方向的边距变换为默认 PDF 坐标中的新可视框。@author WangYunL */
    public PDRectangle crop(float left, float top, float right, float bottom) {
        Point2D.Float first = toPage.transformPoint(width * left, height * bottom);
        Point2D.Float second = toPage.transformPoint(width * (1 - right), height * (1 - top));
        return new PDRectangle(Math.min(first.x, second.x), Math.min(first.y, second.y),
            Math.abs(second.x - first.x), Math.abs(second.y - first.y));
    }

    private static Matrix viewToPage(PDRectangle box, int rotation) {
        switch (rotation) {
            case ROTATE_RIGHT:
                return new Matrix(0, 1, -1, 0, box.getUpperRightX(), box.getLowerLeftY());
            case ROTATE_HALF:
                return new Matrix(-1, 0, 0, -1, box.getUpperRightX(), box.getUpperRightY());
            case ROTATE_LEFT:
                return new Matrix(0, -1, 1, 0, box.getLowerLeftX(), box.getUpperRightY());
            default:
                return Matrix.getTranslateInstance(box.getLowerLeftX(), box.getLowerLeftY());
        }
    }
}
