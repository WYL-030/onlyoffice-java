package com.onlyoffice.pdf.layout;

import com.onlyoffice.pdf.copy.PdfCopyService;
import com.onlyoffice.pdf.page.PdfPagePlan;
import com.onlyoffice.pdf.page.PdfVectorPage;

import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.multipdf.LayerUtility;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem;
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm;
import org.apache.pdfbox.pdmodel.interactive.viewerpreferences.PDViewerPreferences;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/** 将页面正文及可见静态表单等比放入新的打印纸张。@author WangYunL */
@Service
final class PdfNupService {
    private static final float MARGIN = 28;
    private static final float GUTTER = 10;
    private static final float BORDER_COLOR = 0.66f;
    private static final float BORDER_WEIGHT = 0.5f;
    private static final float DUPLEX_PDF_VERSION = 1.7f;
    private final PdfCopyService copies;

    PdfNupService(PdfCopyService copies) {
        this.copies = copies;
    }

    PdfCopyService.Download impose(String id, PdfNupRequest request) throws IOException {
        return copies.create(id, request.updatedAt, request.booklet ? "-册子" : "-合版",
            (source, target) -> write(source, target, request));
    }

    private void write(PDDocument source, Path target, PdfNupRequest request) throws IOException {
        int pageCount = source.getNumberOfPages();
        if (pageCount < 1 || request.pages.stream().anyMatch(page -> page > pageCount)) {
            throw PdfPagePlan.invalid("页码须在来源 PDF 的实际范围内");
        }
        flattenFields(source);
        PdfNupPageOrder order = new PdfNupPageOrder(request, pageCount);
        try (PDDocument output = new PDDocument(IOUtils.createTempFileOnlyStreamCache())) {
            output.setVersion(Math.max(output.getVersion(), source.getVersion()));
            if (request.booklet) {
                preferShortEdgeDuplex(output);
            }
            LayerUtility importer = new LayerUtility(output);
            Map<Integer, PdfVectorPage> imported = new HashMap<>(request.pages.size());
            PDDocumentOutline outline = signatureOutline(output, order);
            for (int face = 0; face < order.faces; face++) {
                PDPage sheet = new PDPage(new PDRectangle(request.paper.getWidth(), request.paper.getHeight()));
                output.addPage(sheet);
                addSignatureBookmark(outline, order, face, sheet);
                try (PDPageContentStream stream = new PDPageContentStream(output, sheet)) {
                    writeFace(source, request, order, face, importer, imported, stream);
                }
            }
            if (outline != null) {
                outline.openNode();
            }
            output.save(target.toFile());
        }
    }

    /** 实际分为多帖时为每帖输出正面建立书签。@author WangYunL */
    private PDDocumentOutline signatureOutline(PDDocument output, PdfNupPageOrder order) {
        if (!order.hasMultipleSignatures()) {
            return null;
        }
        PDDocumentOutline outline = new PDDocumentOutline();
        output.getDocumentCatalog().setDocumentOutline(outline);
        return outline;
    }

    private void addSignatureBookmark(PDDocumentOutline outline, PdfNupPageOrder order, int face, PDPage page) {
        if (outline == null || face != order.signatureStartFace(face)) {
            return;
        }
        PDOutlineItem bookmark = new PDOutlineItem();
        bookmark.setTitle("第 " + order.signatureNumber(face) + " 帖 · 第 "
            + order.signatureFirstSheet(face) + "–" + order.signatureLastSheet(face) + " 张纸");
        bookmark.setDestination(page);
        outline.addLast(bookmark);
    }

    /** 每个纸面独立生成；纯空白反面也保留，保证后续双面打印的纸张配对。@author WangYunL */
    private void writeFace(PDDocument source, PdfNupRequest request, PdfNupPageOrder order, int face,
                           LayerUtility importer, Map<Integer, PdfVectorPage> imported, PDPageContentStream stream) throws IOException {
        for (int cell = 0; cell < order.cells; cell++) {
            int number = order.sourcePage(face, cell);
            if (number == 0) {
                continue;
            }
            PdfVectorPage page = imported.get(number);
            if (page == null) {
                page = new PdfVectorPage(source, source.getPage(number - 1), importer);
                if (!request.pages.isEmpty()) {
                    imported.put(number, page);
                }
            }
            place(stream, page, cell, request);
        }
    }

    /** 为识别 PDF 打印偏好的阅读器设置短边翻转和原始比例。@author WangYunL */
    private void preferShortEdgeDuplex(PDDocument output) {
        output.setVersion(Math.max(output.getVersion(), DUPLEX_PDF_VERSION));
        PDViewerPreferences preferences = new PDViewerPreferences();
        preferences.setDuplex(PDViewerPreferences.DUPLEX.DuplexFlipShortEdge);
        preferences.setPrintScaling(PDViewerPreferences.PRINT_SCALING.None);
        output.getDocumentCatalog().setViewerPreferences(preferences);
    }

    /** 只在内存中的源快照固化字段已有外观，动态 XFA 需要原有表单阅读器。@author WangYunL */
    private void flattenFields(PDDocument source) throws IOException {
        // 读取已有表单对象，避免对普通页面执行兼容性修补。@author WangYunL
        PDAcroForm form = source.getDocumentCatalog().getAcroForm(null);
        if (form == null) {
            return;
        }
        if (form.xfaIsDynamic()) {
            throw PdfPagePlan.invalid("动态 XFA 表单请在原有阅读器中打印");
        }
        if (form.getNeedAppearances()) {
            form.refreshAppearances();
        }
        form.flatten();
    }

    /** 从左上开始填充格位，按可视页尺寸等比缩放并居中。@author WangYunL */
    private void place(PDPageContentStream stream, PdfVectorPage page, int index, PdfNupRequest request) throws IOException {
        float width = cellSize(request.paper.getWidth(), request.columns);
        float height = cellSize(request.paper.getHeight(), request.rows);
        float x = MARGIN + (index % request.columns) * (width + GUTTER);
        float y = request.paper.getHeight() - MARGIN - height - (index / request.columns) * (height + GUTTER);
        page.draw(stream, new PDRectangle(x, y, width, height));
        if (request.borders) {
            stream.setStrokingColor(BORDER_COLOR);
            stream.setLineWidth(BORDER_WEIGHT);
            stream.addRect(x, y, width, height);
            stream.stroke();
        }
    }

    private float cellSize(float paperSide, int cells) {
        return (paperSide - MARGIN * 2 - (cells - 1) * GUTTER) / cells;
    }

}
