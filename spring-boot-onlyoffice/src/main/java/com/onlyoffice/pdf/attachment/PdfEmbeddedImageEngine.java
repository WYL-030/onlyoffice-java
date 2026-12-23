package com.onlyoffice.pdf.attachment;

import org.apache.pdfbox.contentstream.PDFGraphicsStreamEngine;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;

import java.awt.geom.Point2D;
import java.io.IOException;

/** 遍历页面内容和表单对象，只收集被内容流调用的位图。@author WangYunL */
final class PdfEmbeddedImageEngine extends PDFGraphicsStreamEngine {
    private final PdfEmbeddedImageArchive archive;
    private final int pageNumber;
    private Point2D point;

    PdfEmbeddedImageEngine(PDPage page, int pageNumber, PdfEmbeddedImageArchive archive) {
        super(page);
        this.pageNumber = pageNumber;
        this.archive = archive;
    }

    @Override
    public void drawImage(PDImage image) throws IOException {
        archive.append(pageNumber, image);
    }

    @Override
    public void appendRectangle(Point2D first, Point2D second, Point2D third, Point2D fourth) {
        point = first;
    }

    @Override
    public void moveTo(float x, float y) {
        point = new Point2D.Float(x, y);
    }

    @Override
    public void lineTo(float x, float y) {
        moveTo(x, y);
    }

    @Override
    public void curveTo(float x1, float y1, float x2, float y2, float x3, float y3) {
        moveTo(x3, y3);
    }

    @Override
    public Point2D getCurrentPoint() {
        return point;
    }

    @Override
    public void closePath() {
    }

    @Override
    public void endPath() {
        point = null;
    }

    @Override
    public void strokePath() {
        endPath();
    }

    @Override
    public void fillPath(int windingRule) {
        endPath();
    }

    @Override
    public void fillAndStrokePath(int windingRule) {
        endPath();
    }

    @Override
    public void clip(int windingRule) {
    }

    @Override
    public void shadingFill(COSName shadingName) {
    }
}
