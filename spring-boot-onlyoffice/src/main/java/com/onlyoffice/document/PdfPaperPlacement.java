package com.onlyoffice.document;

import org.apache.pdfbox.pdmodel.common.PDRectangle;

import java.awt.geom.AffineTransform;
import java.awt.geom.Point2D;

/** 记录每个输出页从源 PDF 坐标到实际成品坐标的等比变换。@author WangYunL */
final class PdfPaperPlacement {
    private static final int POINT_COORDINATES = 2;
    private final AffineTransform transform;
    private final PDRectangle visible;
    private final double zoomAdjustment;

    PdfPaperPlacement(AffineTransform transform, PDRectangle visible, double zoomAdjustment) {
        this.transform = transform;
        this.visible = visible;
        this.zoomAdjustment = zoomAdjustment;
    }

    boolean swapsSides() {
        return Math.abs(transform.getShearX()) > Math.abs(transform.getScaleX());
    }

    float x(float sourceX, float sourceY) {
        return map(sourceX, sourceY).x;
    }

    float y(float sourceX, float sourceY) {
        return map(sourceX, sourceY).y;
    }

    float zoom(float sourceZoom) {
        return (float) (sourceZoom * zoomAdjustment);
    }

    private Point2D.Float map(float x, float y) {
        Point2D.Float point = new Point2D.Float(x, y);
        transform.transform(point, point);
        return point;
    }

    PDRectangle rectangle(float left, float bottom, float right, float top) {
        Point2D.Float first = map(left, bottom);
        Point2D.Float second = map(right, top);
        return new PDRectangle(Math.min(first.x, second.x), Math.min(first.y, second.y),
            Math.abs(second.x - first.x), Math.abs(second.y - first.y));
    }

    /** 页面点击范围裁切至原可见内容，新增加的白边留作普通纸张。@author WangYunL */
    PDRectangle visibleRectangle(PDRectangle rectangle) {
        float left = Math.max(rectangle.getLowerLeftX(), visible.getLowerLeftX());
        float right = Math.min(rectangle.getUpperRightX(), visible.getUpperRightX());
        float bottom = Math.max(rectangle.getLowerLeftY(), visible.getLowerLeftY());
        float top = Math.min(rectangle.getUpperRightY(), visible.getUpperRightY());
        return right > left && top > bottom ? rectangle(left, bottom, right, top) : null;
    }

    /** 完整落在裁切范围内的四边形沿用，边缘部分由已裁切的矩形点击区覆盖。@author WangYunL */
    float[] quadPoints(float[] points) {
        float[] output = new float[points.length];
        for (int index = 0; index < points.length; index += POINT_COORDINATES) {
            if (!visible.contains(points[index], points[index + 1])) {
                return null;
            }
            Point2D.Float point = map(points[index], points[index + 1]);
            output[index] = point.x;
            output[index + 1] = point.y;
        }
        return output;
    }
}
