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
import java.util.HashMap;
import java.util.Map;

/** 用 PDF 矢量表单等比放置来源页，复用同一来源页的内容和字体资源。@author WangYunL */
final class PdfPaperFitter {
    private static final int CAPACITY = 16;
    private final PDDocument target;
    private final PdfUniformPaper paper;
    private final LayerUtility importer;
    private final Map<Integer, PDFormXObject> forms = new HashMap<>(CAPACITY);

    PdfPaperFitter(PDDocument target, PdfUniformPaper paper) {
        this.target = target;
        this.paper = paper;
        importer = new LayerUtility(target);
    }

    PDPage copy(PDDocument source, PDPage page, int number, int rotation,
                Map<PDPage, PdfPaperPlacement> locations) throws IOException {
        PdfPageContent.requireCopyablePage(page, number);
        PdfPageGeometry geometry = new PdfPageGeometry(page, rotation);
        if (!geometry.valid()) {
            throw PdfPagePlan.invalid("第 " + number + " 页的可视尺寸无效，无法统一纸张");
        }
        PDRectangle output = paper.size(geometry.width > geometry.height);
        float margin = paper.margin();
        float scale = Math.min((output.getWidth() - margin * 2) / geometry.width, (output.getHeight() - margin * 2) / geometry.height);
        if (!Float.isFinite(scale) || scale <= 0) {
            throw PdfPagePlan.invalid("第 " + number + " 页的缩放比例无效");
        }
        AffineTransform transform = place(geometry, output, scale);
        PDPage result = new PDPage(output);
        // 选中的空白来源页保留无内容流的页面形式，导航仍使用实际变换。@author WangYunL
        if (page.hasContents()) {
            try (PDPageContentStream stream = new PDPageContentStream(target, result)) {
                stream.transform(new Matrix(transform));
                stream.drawForm(form(source, page, number));
            }
        }
        locations.put(result, new PdfPaperPlacement(transform, page.getCropBox(), page.getUserUnit() / (double) scale));
        return result;
    }

    private static AffineTransform place(PdfPageGeometry geometry, PDRectangle output, float scale) throws IOException {
        AffineTransform transform = new AffineTransform();
        transform.translate((output.getWidth() - geometry.width * scale) / 2, (output.getHeight() - geometry.height * scale) / 2);
        transform.scale(scale, scale);
        try {
            transform.concatenate(geometry.toPage.createAffineTransform().createInverse());
        } catch (NoninvertibleTransformException failure) {
            throw new IOException("PDF 页面坐标无效", failure);
        }
        return transform;
    }

    private PDFormXObject form(PDDocument source, PDPage page, int number) throws IOException {
        PDFormXObject stored = forms.get(number);
        if (stored == null) {
            stored = importer.importPageAsForm(source, page);
            // 裁切之后才在成品纸张内居中，旋转统一由来源到成品的坐标变换处理。@author WangYunL
            stored.setMatrix(new AffineTransform());
            stored.setBBox(page.getCropBox());
            forms.put(number, stored);
        }
        return stored;
    }
}
