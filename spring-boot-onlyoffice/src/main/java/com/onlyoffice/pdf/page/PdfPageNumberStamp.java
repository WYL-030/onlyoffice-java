package com.onlyoffice.pdf.page;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;

import java.io.IOException;

/** 在旋转后的可视裁切区域追加页码文本，原内容流和页面尺寸保持原位。@author WangYunL */
final class PdfPageNumberStamp {
    private static final float FONT_POINTS = 10;
    private static final float MARGIN_POINTS = 18;
    private static final float MARGIN_DIVISOR = 8;
    private static final float UNITS_PER_EM = 1000;
    private static final float BASELINE_FRACTION = 0.22f;

    private final PDDocument document;
    private final Position position;
    private final PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);

    PdfPageNumberStamp(PDDocument document, Position position) {
        this.document = document;
        this.position = position;
    }

    void write(PDPage page, String label) throws IOException {
        PdfPageGeometry geometry = new PdfPageGeometry(page);
        float width = geometry.width;
        float height = geometry.height;
        if (!geometry.valid()) {
            throw PdfPagePlan.invalid("成品中有页面的裁切尺寸无效，无法添加页码");
        }
        float userUnit = page.getUserUnit();
        float unit = Float.isFinite(userUnit) && userUnit > 0 ? userUnit : 1;
        float margin = Math.min(MARGIN_POINTS / unit, Math.min(width, height) / MARGIN_DIVISOR);
        float emWidth = font.getStringWidth(label) / UNITS_PER_EM;
        float size = Math.min(FONT_POINTS / unit, Math.min((width - 2 * margin) / emWidth, height - 2 * margin));
        float x = position.alignment.start(width, emWidth * size, margin);
        float baseline = position.top ? height - margin - size * (1 - BASELINE_FRACTION) : margin + size * BASELINE_FRACTION;
        try (PDPageContentStream stream = new PDPageContentStream(document, page, PDPageContentStream.AppendMode.APPEND, true, true)) {
            stream.transform(geometry.toPage);
            stream.setNonStrokingColor(0f);
            stream.beginText();
            stream.setFont(font, size);
            stream.newLineAtOffset(x, baseline);
            stream.showText(label);
            stream.endText();
        }
    }

    /** 页面旋转完成后的六个页码位置。@author WangYunL */
    enum Position {
        /** 页首左侧。 */
        TOP_LEFT(true, Alignment.LEFT),
        /** 页首居中。 */
        TOP_CENTER(true, Alignment.CENTER),
        /** 页首右侧。 */
        TOP_RIGHT(true, Alignment.RIGHT),
        /** 页脚左侧。 */
        BOTTOM_LEFT(false, Alignment.LEFT),
        /** 页脚居中。 */
        BOTTOM_CENTER(false, Alignment.CENTER),
        /** 页脚右侧。 */
        BOTTOM_RIGHT(false, Alignment.RIGHT);

        final boolean top;
        final Alignment alignment;

        Position(boolean top, Alignment alignment) {
            this.top = top;
            this.alignment = alignment;
        }
    }

    /** 页码文本随实际字宽水平对齐。@author WangYunL */
    private enum Alignment {
        /** 左侧预留边距。 */
        LEFT,
        /** 文本在可视区域居中。 */
        CENTER,
        /** 右侧预留边距。 */
        RIGHT;

        float start(float width, float textWidth, float margin) {
            switch (this) {
                case LEFT:
                    return margin;
                case RIGHT:
                    return width - textWidth - margin;
                default:
                    return (width - textWidth) / 2;
            }
        }
    }
}
