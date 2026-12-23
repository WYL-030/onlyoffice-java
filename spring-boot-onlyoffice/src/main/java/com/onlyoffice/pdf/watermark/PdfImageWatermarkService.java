package com.onlyoffice.pdf.watermark;

import com.onlyoffice.pdf.copy.PdfCopyService;
import com.onlyoffice.pdf.page.PdfPageGeometry;
import com.onlyoffice.pdf.page.PdfPagePlan;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Path;

/** 将自带透明度的图片水印追加到可视页面，沿用 PDF 副本权限和来源版本校验。@author WangYunL */
@Service
final class PdfImageWatermarkService {
    private static final float TRANSPARENCY_VERSION = 1.4f;
    private static final float INSET = 0.05f;
    private final PdfCopyService copies;

    PdfImageWatermarkService(PdfCopyService copies) {
        this.copies = copies;
    }

    PdfCopyService.Download watermark(String id, PdfImageWatermarkRequest request, MultipartFile file) throws IOException {
        return copies.create(id, request.updatedAt, "-图片水印", (pdf, target) -> write(pdf, target, request, file));
    }

    private void write(PDDocument pdf, Path target, PdfImageWatermarkRequest request, MultipartFile file) throws IOException {
        request.pages.requireWithin(pdf.getNumberOfPages());
        PdfImageWatermarkImage watermark = PdfImageWatermarkImage.read(pdf, file);
        PDExtendedGraphicsState state = new PDExtendedGraphicsState();
        state.setNonStrokingAlphaConstant(request.alpha);
        pdf.setVersion(Math.max(pdf.getVersion(), TRANSPARENCY_VERSION));
        int number = 0;
        for (PDPage page : pdf.getPages()) {
            if (request.pages.includes(++number)) {
                stamp(pdf, page, request, watermark, state);
            }
        }
        pdf.save(target.toFile());
    }

    private void stamp(PDDocument pdf, PDPage page, PdfImageWatermarkRequest request, PdfImageWatermarkImage watermark,
                       PDExtendedGraphicsState state) throws IOException {
        PdfPageGeometry geometry = new PdfPageGeometry(page);
        if (!geometry.valid()) {
            throw PdfPagePlan.invalid("PDF 页面可视尺寸无效，无法添加水印");
        }
        boolean swapped = watermark.orientation.swapsDimensions();
        int sourceWidth = swapped ? watermark.image.getHeight() : watermark.image.getWidth();
        int sourceHeight = swapped ? watermark.image.getWidth() : watermark.image.getHeight();
        float shortEdge = Math.min(geometry.width, geometry.height);
        float factor = shortEdge * request.size / Math.max(sourceWidth, sourceHeight);
        float width = sourceWidth * factor;
        float height = sourceHeight * factor;
        float inset = shortEdge * INSET;
        float x = (geometry.width - width) / 2;
        float y = (geometry.height - height) / 2;
        if (!PdfImageWatermarkRequest.CENTER.equals(request.placement)) {
            x = geometry.width - width - inset;
            y = PdfImageWatermarkRequest.TOP_RIGHT.equals(request.placement) ? geometry.height - height - inset : inset;
        }
        try (PDPageContentStream stream = new PDPageContentStream(pdf, page, PDPageContentStream.AppendMode.APPEND, true, true)) {
            stream.transform(geometry.toPage);
            stream.setGraphicsStateParameters(state);
            stream.drawImage(watermark.image, watermark.orientation.placement(x, y, width, height));
        }
    }
}
