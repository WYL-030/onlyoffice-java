package com.onlyoffice.pdf.page;

import org.apache.pdfbox.multipdf.LayerUtility;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.util.Matrix;

import java.awt.geom.AffineTransform;
import java.awt.geom.NoninvertibleTransformException;
import java.io.IOException;

/** 将源页矢量内容等比放入格位，统一应用可视裁切框和旋转。@author WangYunL */
public final class PdfVectorPage {
    private final float width;
    private final float height;
    private final AffineTransform toUpright;
    private final PDFormXObject form;

    public PdfVectorPage(PDDocument source, PDPage page, LayerUtility importer) throws IOException {
        PdfPageGeometry geometry = new PdfPageGeometry(page);
        if (!geometry.valid()) {
            throw PdfPagePlan.invalid("PDF 页面可视尺寸无效，无法排版");
        }
        width = geometry.width;
        height = geometry.height;
        try {
            toUpright = geometry.toPage.createAffineTransform().createInverse();
        } catch (NoninvertibleTransformException failure) {
            throw new IOException("PDF 页面坐标无效", failure);
        }
        form = importer.importPageAsForm(source, page);
        form.setMatrix(new AffineTransform());
        form.setBBox(page.getCropBox());
    }

    /** 只影响当前图形状态，可在同一纸面继续绘制文字或其他幻灯片。@author WangYunL */
    public void draw(PDPageContentStream stream, PDRectangle area) throws IOException {
        float scale = Math.min(area.getWidth() / width, area.getHeight() / height);
        AffineTransform transform = new AffineTransform();
        transform.translate(area.getLowerLeftX() + (area.getWidth() - width * scale) / 2,
            area.getLowerLeftY() + (area.getHeight() - height * scale) / 2);
        transform.scale(scale, scale);
        transform.concatenate(toUpright);
        stream.saveGraphicsState();
        stream.transform(new Matrix(transform));
        stream.drawForm(form);
        stream.restoreGraphicsState();
    }
}
