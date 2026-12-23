package com.onlyoffice.workbook.print;

import com.onlyoffice.conversion.ConversionService;
import com.onlyoffice.pdf.page.PdfPageContent;
import com.onlyoffice.pdf.page.PdfPagePlan;
import com.onlyoffice.workbook.comparison.WorkbookComparisonResult;
import com.onlyoffice.workbook.xml.WorkbookArchiveBudget;

import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/** 保留逐表页尺寸与内容，合并后为每张工作表建立书签。@author WangYunL */
final class WorkbookPrintBatchPdf {
    private static final long MAX_TOTAL_BYTES = 48L * WorkbookArchiveBudget.MIB;

    private WorkbookPrintBatchPdf() {
    }

    static void write(WorkbookPrintBatchSources batch, Path output, WorkbookPrintPreview printing) throws IOException {
        Path scratch = Files.createTempFile("workbook-print-merge-part-", ".pdf");
        try (PDDocument target = new PDDocument(IOUtils.createTempFileOnlyStreamCache())) {
            PdfPageContent copier = new PdfPageContent(target);
            PDDocumentOutline outline = new PDDocumentOutline();
            target.getDocumentCatalog().setDocumentOutline(outline);
            long bytes = 0;
            for (WorkbookPrintSources.Sheet sheet : batch.sheets) {
                try (ConversionService.Result pdf = printing.convert(sheet)) {
                    bytes += pdf.size();
                    requireSize(bytes);
                    try (OutputStream stream = Files.newOutputStream(scratch)) {
                        pdf.copyTo(stream);
                    }
                }
                append(target, copier, outline, scratch, sheet.sheetName);
            }
            outline.openNode();
            target.save(output.toFile());
            requireSize(Files.size(output));
        } finally {
            Files.deleteIfExists(scratch);
        }
    }

    private static void requireSize(long bytes) {
        if (bytes > MAX_TOTAL_BYTES) {
            throw WorkbookComparisonResult.tooLarge("合并打印 PDF 最多 48 MiB，请减少工作表和打印范围");
        }
    }

    private static void append(PDDocument target, PdfPageContent copier, PDDocumentOutline outline, Path source,
                               String sheetName) throws IOException {
        try (PDDocument input = PdfPageContent.open(source)) {
            int count = PdfPageContent.requirePageCount(input);
            if (target.getNumberOfPages() + count > PdfPagePlan.MAX_PAGES) {
                throw WorkbookComparisonResult.tooLarge("合并打印最多 " + PdfPagePlan.MAX_PAGES + " 页");
            }
            for (int index = 0; index < count; index++) {
                PDPage page = copier.copy(input.getPage(index), index + 1, 0);
                target.addPage(page);
                if (index == 0) {
                    PDOutlineItem bookmark = new PDOutlineItem();
                    bookmark.setTitle(sheetName);
                    bookmark.setDestination(page);
                    outline.addLast(bookmark);
                }
            }
        }
    }
}
