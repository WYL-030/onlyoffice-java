package com.onlyoffice.document;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.util.Matrix;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;

/** 在原页内容之后追加不可见文字，坐标按原页裁剪框与旋转变换。@author WangYunL */
final class PdfOcrTextLayer {
    private static final int QUARTER_TURN = 90;
    private static final int HALF_TURN = 180;
    private static final int THREE_QUARTERS = 270;
    private static final int FULL_TURN = 360;
    private static final float BASELINE_FRACTION = 0.18F;
    private static final float GLYPH_WIDTH = 0.5F;

    private PdfOcrTextLayer() {
    }

    static void write(PDDocument document, PdfOcrPlan plan) throws IOException {
        PDFTextStripper stripper = new PDFTextStripper();
        for (PdfOcrPlan.Page page : plan.pages) {
            if (page.number > document.getNumberOfPages()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "识别结果的页码超出原 PDF 范围");
            }
            stripper.setStartPage(page.number);
            stripper.setEndPage(page.number);
            if (stripper.getText(document).codePoints().anyMatch(PdfOcrTextLayer::visibleText)) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "第 " + page.number + " 页已有文字层，请重新读取扫描件");
            }
        }
        PdfOcrFont font = new PdfOcrFont(document, plan);
        for (PdfOcrPlan.Page page : plan.pages) {
            append(document, document.getPage(page.number - 1), page, font);
        }
    }

    private static boolean visibleText(int code) {
        return !Character.isWhitespace(code) && !Character.isSpaceChar(code) && !Character.isISOControl(code);
    }

    private static void append(PDDocument document, PDPage page, PdfOcrPlan.Page data, PdfOcrFont font) throws IOException {
        PageSpace space = new PageSpace(page);
        try (PDPageContentStream stream = new PDPageContentStream(document, page, PDPageContentStream.AppendMode.APPEND, true, true)) {
            stream.beginText();
            stream.setRenderingMode(RenderingMode.NEITHER);
            for (PdfOcrPlan.Line line : data.lines) {
                float height = line.height * space.height;
                float width = line.width * space.width;
                float horizontal = width / (height * line.text.codePointCount(0, line.text.length()) * GLYPH_WIDTH);
                stream.setFont(font.font, height);
                stream.setTextMatrix(space.matrix(line, horizontal));
                // token 只含本类生成的十六进制字符，原始文字从 Unicode 映射取回。@author WangYunL
                stream.appendRawCommands(font.token(line.text));
            }
            stream.endText();
        }
    }

    /** 将阅读方向的坐标映射回原 PDF 用户坐标，保留非零裁剪框偏移。@author WangYunL */
    private static final class PageSpace {
        private final PDRectangle crop;
        private final int rotation;
        private final float width;
        private final float height;

        PageSpace(PDPage page) {
            crop = page.getCropBox();
            rotation = Math.floorMod(page.getRotation(), FULL_TURN);
            boolean side = rotation == QUARTER_TURN || rotation == THREE_QUARTERS;
            width = side ? crop.getHeight() : crop.getWidth();
            height = side ? crop.getWidth() : crop.getHeight();
            if (!validDimension(width) || !validDimension(height)) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "原 PDF 的裁剪框无效");
            }
        }

        private static boolean validDimension(float value) {
            return Float.isFinite(value) && value > 0;
        }

        Matrix matrix(PdfOcrPlan.Line line, float horizontal) {
            float advance = line.x * width;
            float baseline = (line.y + line.height * BASELINE_FRACTION) * height;
            switch (rotation) {
                case QUARTER_TURN:
                    return new Matrix(0, horizontal, -1, 0, crop.getUpperRightX() - baseline, crop.getLowerLeftY() + advance);
                case HALF_TURN:
                    return new Matrix(-horizontal, 0, 0, -1, crop.getUpperRightX() - advance, crop.getUpperRightY() - baseline);
                case THREE_QUARTERS:
                    return new Matrix(0, -horizontal, 1, 0, crop.getLowerLeftX() + baseline, crop.getUpperRightY() - advance);
                default:
                    return new Matrix(horizontal, 0, 0, 1, crop.getLowerLeftX() + advance, crop.getLowerLeftY() + baseline);
            }
        }
    }
}
