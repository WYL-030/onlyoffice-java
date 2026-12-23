package com.onlyoffice.pdf.watermark;

import com.onlyoffice.pdf.copy.PdfCopyService;
import com.onlyoffice.pdf.page.PdfOutputFonts;
import com.onlyoffice.pdf.page.PdfPageGeometry;
import com.onlyoffice.pdf.page.PdfPagePlan;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState;
import org.apache.pdfbox.util.Matrix;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Collections;

/** 按最终阅读方向追加透明水印，PDF 正文、资源与导航继续使用原有对象。@author WangYunL */
@Service
public final class PdfWatermarkService {
    private static final int TILE_COLUMNS = 2;
    private static final int TILE_ROWS = 3;
    private static final float FONT_UNITS = 1000;
    private static final float TRANSPARENCY_PDF_VERSION = 1.4f;
    private static final float FIT_FRACTION = 0.82f;
    private static final float CENTER_FONT_FRACTION = 0.105f;
    private static final float TILE_FONT_FRACTION = 0.18f;
    private static final float BASELINE_FRACTION = 0.30f;
    private static final float RED = 69 / 255f;
    private static final float GREEN = 79 / 255f;
    private static final float BLUE = 98 / 255f;
    private final PdfCopyService copies;
    private final PdfOutputFonts fonts;

    PdfWatermarkService(PdfCopyService copies, PdfOutputFonts fonts) {
        this.copies = copies;
        this.fonts = fonts;
    }

    PdfCopyService.Download watermark(String id, PdfWatermarkRequest request) throws IOException {
        return copies.create(id, request.updatedAt, "-水印副本", (pdf, target) -> write(pdf, target, request));
    }

    /** 原位水印工具与分享的独立页面副本共用绘制实现。@author WangYunL */
    public void write(PDDocument pdf, Path target, PdfWatermarkRequest request) throws IOException {
        request.pages.requireWithin(pdf.getNumberOfPages());
        PDFont font = fonts.load(pdf, Collections.singletonList(request.text), "文字水印");
        float emWidth;
        try {
            emWidth = font.getStringWidth(request.text) / FONT_UNITS;
        } catch (IllegalArgumentException failure) {
            throw PdfPagePlan.invalid("当前字体缺少水印文字的字形，请调整文字");
        }
        if (emWidth <= 0) {
            throw PdfPagePlan.invalid("请输入可见水印文字");
        }
        PDExtendedGraphicsState alpha = new PDExtendedGraphicsState();
        alpha.setNonStrokingAlphaConstant(request.alpha);
        pdf.setVersion(Math.max(pdf.getVersion(), TRANSPARENCY_PDF_VERSION));
        int number = 0;
        for (PDPage page : pdf.getPages()) {
            if (request.pages.includes(++number)) {
                stamp(pdf, page, request, font, emWidth, alpha);
            }
        }
        pdf.save(target.toFile());
    }

    /** 用可视坐标布置单个或多个水印，旋转和偏移按原裁切框转换。@author WangYunL */
    private void stamp(PDDocument pdf, PDPage page, PdfWatermarkRequest request, PDFont font, float emWidth,
                       PDExtendedGraphicsState alpha) throws IOException {
        PdfPageGeometry geometry = new PdfPageGeometry(page);
        if (!geometry.valid()) {
            throw PdfPagePlan.invalid("PDF 页面可视尺寸无效，无法添加水印");
        }
        int columns = request.tiled ? TILE_COLUMNS : 1;
        int rows = request.tiled ? TILE_ROWS : 1;
        float width = geometry.width / columns;
        float height = geometry.height / rows;
        double radians = Math.toRadians(request.angle);
        float size = fittedSize(width, height, emWidth, radians, request.tiled);
        try (PDPageContentStream stream = new PDPageContentStream(pdf, page, PDPageContentStream.AppendMode.APPEND, true, true)) {
            stream.transform(geometry.toPage);
            stream.setGraphicsStateParameters(alpha);
            stream.setNonStrokingColor(RED, GREEN, BLUE);
            for (int row = 0; row < rows; row++) {
                for (int column = 0; column < columns; column++) {
                    float x = width * (column + 0.5f);
                    float y = height * (row + 0.5f);
                    stream.beginText();
                    stream.setFont(font, size);
                    stream.setTextMatrix(Matrix.getRotateInstance(radians, x, y));
                    stream.newLineAtOffset(-emWidth * size / 2, -size * BASELINE_FRACTION);
                    stream.showText(request.text);
                    stream.endText();
                }
            }
        }
    }

    /** 旋转后的文字仍留在所在区域内，长文字与小尺寸页自动缩小字号。@author WangYunL */
    private float fittedSize(float width, float height, float emWidth, double angle, boolean tiled) {
        double cos = Math.abs(Math.cos(angle));
        double sin = Math.abs(Math.sin(angle));
        double horizontal = width * FIT_FRACTION / (emWidth * cos + sin);
        double vertical = height * FIT_FRACTION / (emWidth * sin + cos);
        float preferred = Math.min(width, height) * (tiled ? TILE_FONT_FRACTION : CENTER_FONT_FRACTION);
        return (float) Math.min(preferred, Math.min(horizontal, vertical));
    }
}
