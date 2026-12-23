package com.onlyoffice.document.share;

import com.onlyoffice.pdf.copy.PdfCopyService;
import com.onlyoffice.pdf.page.PdfPageContent;
import com.onlyoffice.pdf.page.PdfPagePlan;
import com.onlyoffice.pdf.page.PdfPageSelectionWriter;
import com.onlyoffice.pdf.watermark.PdfWatermarkRequest;
import com.onlyoffice.pdf.watermark.PdfWatermarkService;

import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/** 将已授权原始 PDF 的页面移入独立分享文件，再写入可见的平铺水印。@author WangYunL */
@Service
class DocumentSharePdf {
    private final PdfCopyService copies;
    private final PdfWatermarkService watermark;

    DocumentSharePdf(PdfCopyService copies, PdfWatermarkService watermark) {
        this.copies = copies;
        this.watermark = watermark;
    }

    PdfCopyService.Download prepare(String id, Instant updatedAt, String text) throws IOException {
        PdfWatermarkRequest request = PdfWatermarkRequest.forShare(updatedAt, text);
        return copies.create(id, updatedAt, "-分享", (source, path) -> {
            int count = PdfPageContent.requirePageCount(source);
            if (count > PdfPagePlan.MAX_PAGES) {
                throw PdfPagePlan.invalid("单个 PDF 分享最多支持 " + PdfPagePlan.MAX_PAGES + " 页");
            }
            List<Integer> pages = IntStream.rangeClosed(1, count).boxed().collect(Collectors.toList());
            try (PDDocument pdf = new PDDocument(IOUtils.createTempFileOnlyStreamCache())) {
                PdfPageSelectionWriter.copyInto(source, pdf, pages, true, true);
                watermark.write(pdf, path, request);
            }
        });
    }
}
