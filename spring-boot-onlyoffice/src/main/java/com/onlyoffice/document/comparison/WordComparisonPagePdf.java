package com.onlyoffice.document.comparison;

import com.onlyoffice.conversion.ConversionService;
import com.onlyoffice.pdf.page.PdfOutputFonts;
import com.onlyoffice.pdf.page.PdfVectorPage;

import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.multipdf.LayerUtility;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;

/** 将比较快照的指定页等比排到选定纸张，原稿先于新版。@author WangYunL */
@Service
public class WordComparisonPagePdf {
    private static final float MARGIN = 22;
    private static final float GUTTER = 18;
    private static final float HEADER = 22;
    private static final String NO_PAGE = "无对应页";
    private final ConversionService conversion;
    private final PdfOutputFonts fonts;
    private final Semaphore slots = new Semaphore(1);

    WordComparisonPagePdf(ConversionService conversion, PdfOutputFonts fonts) {
        this.conversion = conversion;
        this.fonts = fonts;
    }

    /** 使用原有转换流程处理已授权快照，每次只为两侧各生成一份临时 PDF。@author WangYunL */
    public void write(Path original, Path revised, List<PagePair> pairs, Paper paper, Layout layout, Path output) throws IOException {
        if (!slots.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "另有 Word 页对正在导出，请稍后重试");
        }
        // 整批都没有对应页的一侧无需转换。@author WangYunL
        try (ConversionService.Result leftResult = pairs.stream().anyMatch(pair -> pair.original != null) ? convert(original, "original.docx") : null;
             ConversionService.Result rightResult = pairs.stream().anyMatch(pair -> pair.revised != null) ? convert(revised, "revised.docx") : null;
             PDDocument left = leftResult == null ? null : leftResult.openPdf();
             PDDocument right = rightResult == null ? null : rightResult.openPdf()) {
            render(left, right, pairs, paper.forLayout(layout), layout, output);
        } finally {
            slots.release();
        }
    }

    private ConversionService.Result convert(Path source, String name) throws IOException {
        try (InputStream input = Files.newInputStream(source)) {
            return conversion.previewDocxToPdf(name, input, null);
        }
    }

    private void render(PDDocument left, PDDocument right, List<PagePair> pairs, PDRectangle paper, Layout layout,
                        Path output) throws IOException {
        for (PagePair pair : pairs) {
            page(left, pair.original, "原稿");
            page(right, pair.revised, "新版");
        }
        try (PDDocument target = new PDDocument(IOUtils.createTempFileOnlyStreamCache())) {
            PDDocumentOutline outline = new PDDocumentOutline();
            target.getDocumentCatalog().setDocumentOutline(outline);
            PDFont font = fonts.load(target, Arrays.asList("原稿 · 第 0123456789 页", "新版", NO_PAGE), "Word 页对 PDF");
            LayerUtility importer = new LayerUtility(target);
            Map<Integer, PdfVectorPage> original = new HashMap<>(pairs.size());
            Map<Integer, PdfVectorPage> revised = new HashMap<>(pairs.size());
            PDRectangle originalArea = layout.area(paper, false);
            PDRectangle revisedArea = layout.area(paper, true);
            for (PagePair pair : pairs) {
                PDPage sheet = new PDPage(paper);
                target.addPage(sheet);
                appendOutline(outline, sheet, target.getNumberOfPages(), pair);
                try (PDPageContentStream stream = new PDPageContentStream(target, sheet)) {
                    heading(stream, font, "原稿 · " + pageLabel(pair.original), originalArea);
                    heading(stream, font, "新版 · " + pageLabel(pair.revised), revisedArea);
                    if (pair.original != null) {
                        vector(original, left, pair.original, importer).draw(stream, originalArea);
                    }
                    if (pair.revised != null) {
                        vector(revised, right, pair.revised, importer).draw(stream, revisedArea);
                    }
                }
            }
            target.save(output.toFile());
        }
    }

    /** 页对输出使用 ISO 纸型，方向由排版方式决定。@author WangYunL */
    public enum Paper {
        /** 常规办公纸型。 */
        A4(PDRectangle.A4),
        /** 宽表格可用的大纸型。 */
        A3(PDRectangle.A3);

        private final PDRectangle size;

        Paper(PDRectangle size) {
            this.size = size;
        }

        PDRectangle forLayout(Layout layout) {
            return layout == Layout.TOP_BOTTOM
                ? new PDRectangle(size.getWidth(), size.getHeight())
                : new PDRectangle(size.getHeight(), size.getWidth());
        }
    }

    /** 为每稿预留独立标题和正文区域。@author WangYunL */
    public enum Layout {
        /** 横向纸张，原稿居左。 */
        SIDE_BY_SIDE,
        /** 纵向纸张，原稿居上。 */
        TOP_BOTTOM;

        PDRectangle area(PDRectangle paper, boolean revised) {
            float width = paper.getWidth() - 2 * MARGIN;
            float height = paper.getHeight() - 2 * MARGIN;
            if (this == TOP_BOTTOM) {
                float row = (height - GUTTER) / 2;
                float bottom = revised ? MARGIN : MARGIN + row + GUTTER;
                return new PDRectangle(MARGIN, bottom, width, row - HEADER);
            }
            float column = (width - GUTTER) / 2;
            float left = revised ? MARGIN + column + GUTTER : MARGIN;
            return new PDRectangle(left, MARGIN, column, height - HEADER);
        }
    }

    /** 目录指向实际输出页，同一源页参与多组时仍可逐组进入。@author WangYunL */
    private static void appendOutline(PDDocumentOutline outline, PDPage sheet, int index, PagePair pair) {
        PDPageFitDestination destination = new PDPageFitDestination();
        destination.setPage(sheet);
        PDOutlineItem item = new PDOutlineItem();
        item.setTitle("第 " + index + " 组 · 原稿" + pageLabel(pair.original) + " · 新版" + pageLabel(pair.revised));
        item.setDestination(destination);
        outline.addLast(item);
    }

    private static String pageLabel(Integer number) {
        return number == null ? NO_PAGE : "第 " + number + " 页";
    }

    /** 不同页对可重用同一源页的矢量内容。@author WangYunL */
    private static PdfVectorPage vector(Map<Integer, PdfVectorPage> cached, PDDocument source, int number,
                                        LayerUtility importer) throws IOException {
        PdfVectorPage vector = cached.get(number);
        if (vector == null) {
            vector = new PdfVectorPage(source, source.getPage(number - 1), importer);
            cached.put(number, vector);
        }
        return vector;
    }

    private static void page(PDDocument source, Integer number, String side) {
        if (number == null) {
            return;
        }
        if (number < 1 || number > source.getNumberOfPages()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, side + "导出页码超出 PDF 排版范围");
        }
    }

    private static void heading(PDPageContentStream stream, PDFont font, String label, PDRectangle area) throws IOException {
        stream.beginText();
        stream.setFont(font, 11);
        stream.newLineAtOffset(area.getLowerLeftX(), area.getUpperRightY() + HEADER);
        stream.showText(label);
        stream.endText();
    }

    /** 每组页对以输入顺序输出一张纸。@author WangYunL */
    public static final class PagePair {
        private final Integer original;
        private final Integer revised;

        public PagePair(Integer original, Integer revised) {
            this.original = original;
            this.revised = revised;
        }
    }
}
