package com.onlyoffice.presentation.handout;

import com.onlyoffice.pdf.page.PdfOutputFonts;
import com.onlyoffice.pdf.page.PdfVectorPage;

import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.multipdf.LayerUtility;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.documentinterchange.markedcontent.PDPropertyList;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitWidthDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;

/** 生成含矢量幻灯片、可搜索讲稿和源页书签的 PDF。@author WangYunL */
@Component
public final class PresentationHandoutPdf {
    private static final float MARGIN = 42;
    private static final float NARROW_MARGIN = 28.35f;
    private static final float NARROW_FOOTER_CLEARANCE = 44;
    private static final float HEADING_SIZE = 15;
    private static final float NOTE_SIZE = 11;
    private static final float MARGIN_TEXT_SIZE = 9;
    private static final float HEADER_INSET = 22;
    private static final float FOOTER_BASELINE = 18;
    private static final float PAGE_NUMBER_BASELINE = 31;
    private static final float LINE_HEIGHT = 15;
    private static final float MIN_BASELINE = 58;
    private static final float LABEL_SPACE = 22;
    private static final float GAP = 22;
    private static final float TEXT_STROKE = 0.16f;
    private static final int THREE_COLUMN_LAYOUT = 9;
    private static final int WRITING_LAYOUT = 3;
    private static final int WRITING_LINE_COUNT = 7;
    private static final float GRID_HEADING_SIZE = 10;
    private static final float GRID_COLUMN_GAP = 14;
    private static final int MAX_OUTPUT_PAGES = 360;
    private static final String NOTES_HEADING = "演讲者备注";
    private static final String OUTLINE_TITLE = "幻灯片文字提纲";
    private static final String OUTLINE_CONTINUED = " · 提纲续页";
    private static final COSName ACTUAL_TEXT = COSName.getPDFName("ActualText");
    private static final COSName TEXT_SPAN = COSName.getPDFName("Span");
    private final PdfOutputFonts fonts;

    PresentationHandoutPdf(PdfOutputFonts fonts) {
        this.fonts = fonts;
    }

    /** 单张画面和备注模式分别处理，画面按选定纸面容量分组。@author WangYunL */
    public Result write(PDDocument source, Path target, List<Slide> slides, PageStyle style, int slidesPerSheet,
                        boolean includeNotes) throws IOException {
        return render(source, target, slides, style, slidesPerSheet, includeNotes);
    }

    /** 文字提纲复用纸面、字体和书签，无需源画面的 PDF。@author WangYunL */
    public Result writeOutline(Path target, List<Slide> slides, PageStyle style) throws IOException {
        return render(null, target, slides, style, 0, false);
    }

    private Result render(PDDocument source, Path target, List<Slide> slides, PageStyle style, int slidesPerSheet,
                          boolean includeNotes) throws IOException {
        try (PDDocument output = new PDDocument(IOUtils.createTempFileOnlyStreamCache())) {
            boolean outline = source == null;
            if (!outline) {
                output.setVersion(Math.max(source.getVersion(), output.getVersion()));
            }
            output.getDocumentInformation().setTitle(outline ? OUTLINE_TITLE : includeNotes ? "演讲备注讲义" : "幻灯片讲义");
            PDFont font = fonts.load(output, Collections.singletonList(outline ? OUTLINE_TITLE : NOTES_HEADING), "PPTX 讲义");
            Layout layout = new Layout(source, output, style, font);
            if (outline) {
                layout.outline(slides);
            } else if (includeNotes) {
                for (Slide slide : slides) {
                    layout.withNotes(slide);
                }
            } else {
                for (int offset = 0; offset < slides.size(); offset += slidesPerSheet) {
                    layout.grid(slides.subList(offset, Math.min(offset + slidesPerSheet, slides.size())), slidesPerSheet);
                }
            }
            output.save(target.toFile());
            return new Result(output.getNumberOfPages(), layout.body.missingGlyphs() + layout.marginText.missingGlyphs());
        }
    }

    /** 各版式共用纸张和用户指定的纸面标记。@author WangYunL */
    public static final class PageStyle {
        final PDRectangle paper;
        final String header;
        final String footer;
        final boolean showPageNumbers;
        final boolean columnFirst;
        final boolean showSlideFrames;
        final boolean showSlideNumbers;
        final boolean narrowMargins;

        public PageStyle(PDRectangle paper, String header, String footer, boolean showPageNumbers, boolean columnFirst,
                         boolean showSlideFrames, boolean showSlideNumbers, boolean narrowMargins) {
            this.paper = paper;
            this.header = header;
            this.footer = footer;
            this.showPageNumbers = showPageNumbers;
            this.columnFirst = columnFirst;
            this.showSlideFrames = showSlideFrames;
            this.showSlideNumbers = showSlideNumbers;
            this.narrowMargins = narrowMargins;
        }
    }

    /** 输入序号来自同一份文稿的冻结页序。@author WangYunL */
    public static final class Slide {
        final int number;
        final boolean hidden;
        final String notes;

        public Slide(int number, boolean hidden, String notes) {
            this.number = number;
            this.hidden = hidden;
            this.notes = notes;
        }

        private String title() {
            return "第 " + number + " 张" + (hidden ? " · 隐藏页" : "");
        }
    }

    /** 提供导出结果页数与需要回查源稿的缺字提示。@author WangYunL */
    public static final class Result {
        public final int pages;
        public final int missingGlyphs;

        private Result(int pages, int missingGlyphs) {
            this.pages = pages;
            this.missingGlyphs = missingGlyphs;
        }
    }

    /** 每份讲义独立复用字体、导入器和导航树。@author WangYunL */
    private static final class Layout {
        private final PDDocument source;
        private final PDDocument output;
        private final PDRectangle paper;
        private final PDFont font;
        private final PresentationHandoutText body;
        private final PresentationHandoutText marginText;
        private final String header;
        private final String footer;
        private final boolean showPageNumbers;
        private final boolean columnFirst;
        private final boolean showSlideFrames;
        private final boolean showSlideNumbers;
        private final PDDocumentOutline outline = new PDDocumentOutline();
        private final LayerUtility importer;
        private final float contentWidth;
        private final float sideMargin;
        private final float contentTop;
        private final float contentBottom;

        private Layout(PDDocument source, PDDocument output, PageStyle style, PDFont font) throws IOException {
            this.source = source;
            this.output = output;
            this.paper = style.paper;
            this.font = font;
            body = new PresentationHandoutText(font, NOTE_SIZE);
            marginText = new PresentationHandoutText(font, MARGIN_TEXT_SIZE);
            importer = new LayerUtility(output);
            sideMargin = style.narrowMargins ? NARROW_MARGIN : MARGIN;
            contentWidth = paper.getWidth() - sideMargin * 2;
            header = oneLine(style.header, "页眉");
            footer = oneLine(style.footer, "页脚");
            showPageNumbers = style.showPageNumbers;
            // 页眉与成品页码需要独立留白，避免压住画面标题或备注。@author WangYunL
            contentTop = paper.getHeight() - (style.narrowMargins && header.isEmpty() ? NARROW_MARGIN : MARGIN);
            float footerClearance = showPageNumbers || !footer.isEmpty() ? NARROW_FOOTER_CLEARANCE : NARROW_MARGIN;
            contentBottom = style.narrowMargins ? footerClearance : MIN_BASELINE;
            columnFirst = style.columnFirst;
            showSlideFrames = style.showSlideFrames;
            showSlideNumbers = style.showSlideNumbers;
            output.getDocumentCatalog().setDocumentOutline(outline);
        }

        private void withNotes(Slide slide) throws IOException {
            String notes = slide.notes.isEmpty() ? "此页无演讲者备注。" : slide.notes;
            List<String> lines = body.lines(notes, contentWidth);
            PDPage page = sheet();
            float top = contentTop;
            float slideHeight = Math.min(328, paper.getHeight() * 0.40f);
            float notesTop = top - LABEL_SPACE - slideHeight - GAP;
            bookmark(slide, page, paper.getHeight());
            int next;
            try (PDPageContentStream stream = new PDPageContentStream(output, page)) {
                drawSlide(stream, slide, slideArea(sideMargin, top, contentWidth, slideHeight), HEADING_SIZE);
                text(stream, NOTES_HEADING, sideMargin, notesTop, HEADING_SIZE);
                next = noteLines(stream, lines, 0, notesTop - LABEL_SPACE);
                pageDetails(stream);
            }
            while (next < lines.size()) {
                PDPage continuation = sheet();
                try (PDPageContentStream stream = new PDPageContentStream(output, continuation)) {
                    String title = showSlideNumbers ? slide.title() + " · 备注续页" : "备注续页";
                    text(stream, title, sideMargin, top, HEADING_SIZE);
                    next = noteLines(stream, lines, next, top - LABEL_SPACE);
                    pageDetails(stream);
                }
            }
        }

        private int noteLines(PDPageContentStream stream, List<String> lines, int start, float y) throws IOException {
            int next = start;
            while (next < lines.size() && y >= contentBottom) {
                text(stream, lines.get(next++), sideMargin, y, NOTE_SIZE);
                y -= LINE_HEIGHT;
            }
            return next;
        }

        /** 简短提纲共享成品页，长段落续页并保留对应的源页书签。@author WangYunL */
        private void outline(List<Slide> slides) throws IOException {
            PDPage page = outlineSheet();
            float top = contentTop;
            float y = top - LABEL_SPACE - GAP;
            for (Slide slide : slides) {
                String content = slide.notes.isEmpty() ? "此页无可提取文字。" : slide.notes;
                List<String> lines = body.lines(content, contentWidth);
                if (y - LABEL_SPACE < contentBottom) {
                    page = outlineSheet();
                    y = top - LABEL_SPACE - GAP;
                }
                bookmark(slide, page, y + LABEL_SPACE);
                int next = 0;
                do {
                    int start = next;
                    try (PDPageContentStream stream = new PDPageContentStream(output, page, PDPageContentStream.AppendMode.APPEND, true)) {
                        text(stream, slide.title() + (start == 0 ? "" : OUTLINE_CONTINUED), sideMargin, y, HEADING_SIZE);
                        next = noteLines(stream, lines, start, y - LABEL_SPACE);
                    }
                    y -= LABEL_SPACE + (next - start) * LINE_HEIGHT + GAP;
                    if (next < lines.size()) {
                        page = outlineSheet();
                        y = top - LABEL_SPACE - GAP;
                    }
                } while (next < lines.size());
            }
        }

        private PDPage outlineSheet() throws IOException {
            PDPage page = sheet();
            try (PDPageContentStream stream = new PDPageContentStream(output, page)) {
                text(stream, OUTLINE_TITLE, sideMargin, contentTop, HEADING_SIZE);
                pageDetails(stream);
            }
            return page;
        }

        /** 在同一张纸内按行或按列填满格位，书签继续按原稿顺序生成。@author WangYunL */
        private void grid(List<Slide> slides, int slidesPerSheet) throws IOException {
            PDPage page = sheet();
            boolean writing = slidesPerSheet == WRITING_LAYOUT;
            int columns = slidesPerSheet <= WRITING_LAYOUT ? 1 : slidesPerSheet == THREE_COLUMN_LAYOUT ? 3 : 2;
            int paperColumns = writing ? 2 : columns;
            int rows = slidesPerSheet / columns;
            float top = contentTop;
            float height = (top - contentBottom - (rows - 1) * GAP) / rows - LABEL_SPACE;
            float width = (contentWidth - (paperColumns - 1) * GRID_COLUMN_GAP) / paperColumns;
            float headingSize = paperColumns == 1 ? HEADING_SIZE : GRID_HEADING_SIZE;
            try (PDPageContentStream stream = new PDPageContentStream(output, page)) {
                for (int index = 0; index < slides.size(); index++) {
                    Slide slide = slides.get(index);
                    int column = columnFirst ? index / rows : index % columns;
                    int row = columnFirst ? index % rows : index / columns;
                    float x = sideMargin + column * (width + GRID_COLUMN_GAP);
                    float y = top - row * (height + LABEL_SPACE + GAP);
                    bookmark(slide, page, y + LABEL_SPACE);
                    PDRectangle area = slideArea(x, y, width, height);
                    drawSlide(stream, slide, area, headingSize);
                    if (writing) {
                        writingLines(stream, area);
                    }
                }
                pageDetails(stream);
            }
        }

        /** 手写横线只绘制在有幻灯片对应的行，与画面区并排。@author WangYunL */
        private void writingLines(PDPageContentStream stream, PDRectangle area) throws IOException {
            float left = area.getUpperRightX() + GRID_COLUMN_GAP;
            float right = paper.getWidth() - sideMargin;
            float spacing = area.getHeight() / (WRITING_LINE_COUNT + 1);
            stream.setStrokingColor(0.55f);
            stream.setLineWidth(0.45f);
            for (int line = 1; line <= WRITING_LINE_COUNT; line++) {
                float y = area.getUpperRightY() - spacing * line;
                stream.moveTo(left, y);
                stream.lineTo(right, y);
            }
            stream.stroke();
        }

        private PDRectangle slideArea(float x, float top, float width, float height) {
            return new PDRectangle(x, top - LABEL_SPACE - height, width, height);
        }

        /** 纸面标签与边框独立绘制，原稿书签保留在同一位置。@author WangYunL */
        private void drawSlide(PDPageContentStream stream, Slide slide, PDRectangle area, float headingSize) throws IOException {
            if (showSlideNumbers) {
                text(stream, slide.title(), area.getLowerLeftX(), area.getUpperRightY() + LABEL_SPACE, headingSize);
            }
            PdfVectorPage vector = new PdfVectorPage(source, source.getPage(slide.number - 1), importer);
            vector.draw(stream, area);
            if (showSlideFrames) {
                stream.setStrokingColor(0.72f);
                stream.setLineWidth(0.45f);
                stream.addRect(area.getLowerLeftX(), area.getLowerLeftY(), area.getWidth(), area.getHeight());
                stream.stroke();
            }
        }

        private void text(PDPageContentStream stream, String text, float x, float y, float size) throws IOException {
            if (!text.isEmpty()) {
                stream.saveGraphicsState();
                stream.setNonStrokingColor(0.15f);
                stream.setStrokingColor(0.15f);
                stream.setLineWidth(TEXT_STROKE);
                // 同一字形可能对应多个汉字编码，标记实际文本用于搜索和复制。@author WangYunL
                COSDictionary semantics = new COSDictionary();
                semantics.setItem(ACTUAL_TEXT, new COSString(text));
                stream.beginMarkedContent(TEXT_SPAN, PDPropertyList.create(semantics));
                stream.beginText();
                stream.setRenderingMode(RenderingMode.FILL_STROKE);
                stream.setFont(font, size);
                stream.newLineAtOffset(x, y);
                stream.showText(text);
                stream.endText();
                stream.endMarkedContent();
                stream.restoreGraphicsState();
            }
        }

        /** 每张成品纸写一次，标记位于内容区之外。@author WangYunL */
        private void pageDetails(PDPageContentStream stream) throws IOException {
            text(stream, header, sideMargin, paper.getHeight() - HEADER_INSET, MARGIN_TEXT_SIZE);
            if (showPageNumbers) {
                text(stream, "讲义第 " + output.getNumberOfPages() + " 页", sideMargin, PAGE_NUMBER_BASELINE, NOTE_SIZE);
            }
            text(stream, footer, sideMargin, FOOTER_BASELINE, MARGIN_TEXT_SIZE);
        }

        private String oneLine(String value, String label) throws IOException {
            List<String> lines = marginText.lines(value, contentWidth);
            if (lines.size() != 1) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, label + "超出纸面宽度，请缩短文字");
            }
            return lines.get(0);
        }

        private PDPage sheet() {
            if (output.getNumberOfPages() >= MAX_OUTPUT_PAGES) {
                throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "讲义超过 360 页，请缩小幻灯片范围");
            }
            PDPage page = new PDPage(new PDRectangle(paper.getWidth(), paper.getHeight()));
            output.addPage(page);
            return page;
        }

        private void bookmark(Slide slide, PDPage page, float top) {
            PDPageFitWidthDestination target = new PDPageFitWidthDestination();
            target.setPage(page);
            target.setTop(Math.round(top));
            PDOutlineItem item = new PDOutlineItem();
            item.setTitle(slide.title());
            item.setDestination(target);
            outline.addLast(item);
        }
    }
}
