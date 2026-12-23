package com.onlyoffice.pdf.layout;

import com.onlyoffice.pdf.copy.PdfCopyService;
import com.onlyoffice.pdf.page.PdfPageGeometry;
import com.onlyoffice.pdf.page.PdfPagePlan;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Path;

/** 对选中页修改 CropBox，沿用原有内容流、资源和页对象。@author WangYunL */
@Service
final class PdfCropService {
    private static final float MIN_PAGE_SIZE = 1;
    private final PdfCopyService copies;

    PdfCropService(PdfCopyService copies) {
        this.copies = copies;
    }

    PdfCopyService.Download crop(String id, PdfCropRequest request) throws IOException {
        return copies.create(id, request.updatedAt, "-裁剪副本", (pdf, target) -> write(pdf, target, request));
    }

    private void write(PDDocument pdf, Path target, PdfCropRequest request) throws IOException {
        request.pages.requireWithin(pdf.getNumberOfPages());
        int number = 0;
        for (PDPage page : pdf.getPages()) {
            number++;
            if (request.pages.includes(number)) {
                cropPage(page, number, request);
            }
        }
        pdf.save(target.toFile());
    }

    private void cropPage(PDPage page, int number, PdfCropRequest request) {
        PdfPageGeometry geometry = new PdfPageGeometry(page);
        if (!geometry.valid()) {
            throw PdfPagePlan.invalid("第 " + number + " 页的可视尺寸无效");
        }
        PDRectangle box = geometry.crop(request.left, request.top, request.right, request.bottom);
        if (box.getWidth() < MIN_PAGE_SIZE || box.getHeight() < MIN_PAGE_SIZE) {
            throw PdfPagePlan.invalid("第 " + number + " 页裁剪后尺寸过小，请缩小裁剪边距");
        }
        page.setCropBox(box);
    }
}
