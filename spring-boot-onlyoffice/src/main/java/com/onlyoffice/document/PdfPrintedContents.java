package com.onlyoffice.document;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDBorderStyleDictionary;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** 将可打印目录插入正文前，复用实际输出页对象生成目录行内链。@author WangYunL */
@Component
final class PdfPrintedContents {
    private static final PDRectangle PAPER = PDRectangle.A4;
    private static final float MARGIN = 45;
    private static final float HEADING_SIZE = 23;
    private static final float TEXT_SIZE = 11;
    private static final float LABEL_SIZE = 9;
    private static final float LINE_HEIGHT = 15;
    private static final float ROW_PADDING = 12;
    private static final float HEADING_BAND = 121;
    private static final float TITLE_LEFT = MARGIN + 31;
    private static final float PDF_COLUMN_WIDTH = 48;
    private static final float BODY_COLUMN_WIDTH = 94;
    private static final float TEXT_GAP = 12;
    private static final float GLYPH_UNITS = 1000;
    private final PdfOutputFonts fonts;

    PdfPrintedContents(PdfOutputFonts fonts) {
        this.fonts = fonts;
    }

    /** 目录先按标题换行分页，再由同一次排版写入双面补页后的真实目标。@author WangYunL */
    Prepared prepare(PDDocument document, List<String> titles, List<PdfPagePlan.Group> groups,
                     PdfPageNumbering.FileSequence numbers, PdfUniformPaper uniformPaper) throws IOException {
        PDRectangle paper = uniformPaper == null ? PAPER : uniformPaper.size(false);
        if (titles.stream().allMatch(String::isEmpty)) {
            return new Prepared(null, Collections.emptyList(), paper);
        }
        PDFont font = fonts.load(document, titles, "打印目录");
        int total = 0;
        int lastSourcePage = -1;
        for (PdfPagePlan.Group group : groups) {
            total += group.count();
            if (group.blank == null) {
                lastSourcePage = total - 1;
            }
        }
        boolean bodyNumbers = lastSourcePage >= 0 && numbers.label(lastSourcePage, total) != null;
        Layout layout = new Layout(font, font.isEmbedded(), bodyNumbers, paper);
        return new Prepared(layout, layout.paginate(titles), paper);
    }

    /** 持有实际字体、换行结果与目录页数，生成时复用同一排版。@author WangYunL */
    static final class Prepared {
        private final Layout layout;
        private final List<List<Row>> sheets;
        private final PDRectangle paper;

        private Prepared(Layout layout, List<List<Row>> sheets, PDRectangle paper) {
            this.layout = layout;
            this.sheets = sheets;
            this.paper = paper;
        }

        int pageCount() {
            return sheets.size();
        }

        /** 目录后的补页沿用当次实际目录纸张。@author WangYunL */
        PDPage blankBackingPage() {
            return new PDPage(new PDRectangle(paper.getWidth(), paper.getHeight()));
        }

        void prepend(PDDocument document, List<List<PDPage>> groups, PdfAssemblyPlacement placement,
                     PdfPageNumbering.FileSequence numbers) throws IOException {
            if (sheets.isEmpty()) {
                return;
            }
            PDPage firstBody = document.getPage(0);
            for (int index = 0; index < sheets.size(); index++) {
                PDPage sheet = blankBackingPage();
                document.getPages().insertBefore(sheet, firstBody);
                layout.draw(document, sheet, sheets.get(index), index + 1, sheets.size(), groups, placement, numbers);
            }
        }
    }

    /** 目录行尺寸和分页只依赖可见文字的实际字宽。@author WangYunL */
    private static final class Layout {
        private final PDFont font;
        private final boolean localized;
        private final boolean bodyNumbers;
        private final float pdfNumberRight;
        private final float titleWidth;
        private final PDRectangle paper;
        private final float firstTop;

        private Layout(PDFont font, boolean localized, boolean bodyNumbers, PDRectangle paper) {
            this.font = font;
            this.localized = localized;
            this.bodyNumbers = bodyNumbers;
            this.paper = paper;
            firstTop = paper.getHeight() - HEADING_BAND;
            pdfNumberRight = paper.getWidth() - MARGIN - (bodyNumbers ? BODY_COLUMN_WIDTH : 0);
            titleWidth = pdfNumberRight - PDF_COLUMN_WIDTH - TITLE_LEFT - TEXT_GAP;
        }

        private List<List<Row>> paginate(List<String> titles) throws IOException {
            List<List<Row>> sheets = new ArrayList<>();
            List<Row> sheet = new ArrayList<>();
            sheets.add(sheet);
            float top = firstTop;
            for (int index = 0; index < titles.size(); index++) {
                if (titles.get(index).isEmpty()) {
                    continue;
                }
                Row row = new Row(index, wrap(titles.get(index)));
                if (top - row.height() < MARGIN) {
                    sheet = new ArrayList<>();
                    sheets.add(sheet);
                    top = firstTop;
                }
                sheet.add(row);
                top -= row.height();
            }
            return sheets;
        }

        private List<String> wrap(String title) throws IOException {
            List<String> lines = new ArrayList<>();
            StringBuilder line = new StringBuilder();
            float length = 0;
            for (int code : title.codePoints().toArray()) {
                String glyph = new String(Character.toChars(code));
                float advance;
                try {
                    advance = width(glyph, TEXT_SIZE);
                } catch (IllegalArgumentException failure) {
                    // 正文目录用可见替代字形，PDF 书签仍可保留原 Unicode 标题。@author WangYunL
                    glyph = "?";
                    advance = width(glyph, TEXT_SIZE);
                }
                if (length + advance > titleWidth && line.length() > 0) {
                    lines.add(line.toString().trim());
                    line.setLength(0);
                    length = 0;
                }
                line.append(glyph);
                length += advance;
            }
            lines.add(line.toString().trim());
            return lines;
        }

        private void draw(PDDocument document, PDPage sheet, List<Row> rows, int page, int total, List<List<PDPage>> groups,
                          PdfAssemblyPlacement placement, PdfPageNumbering.FileSequence numbers) throws IOException {
            try (PDPageContentStream stream = new PDPageContentStream(document, sheet)) {
                stream.setNonStrokingColor(0.15f);
                drawText(stream, localized ? "目录" : "Contents", MARGIN, paper.getHeight() - 71, HEADING_SIZE);
                drawRight(stream, localized ? "PDF 页" : "PDF page", pdfNumberRight, firstTop + 12, LABEL_SIZE);
                if (bodyNumbers) {
                    drawRight(stream, localized ? "正文页码" : "Body folio", paper.getWidth() - MARGIN, firstTop + 12, LABEL_SIZE);
                }
                float top = firstTop;
                line(stream, top);
                for (Row row : rows) {
                    float bottom = top - row.height();
                    int start = placement.physicalStart(row.slot);
                    String label = placement.blank(start) ? null : numbers.label(placement.sequenceStart(row.slot), placement.sequencePages);
                    drawRow(stream, row, top, total + start + 1, label);
                    line(stream, bottom);
                    link(sheet, groups.get(row.slot).get(0), bottom, row.height());
                    top = bottom;
                }
                String footer = (localized ? "目录 " : "Contents ") + page + " / " + total;
                drawRight(stream, footer, paper.getWidth() - MARGIN, MARGIN - 14, LABEL_SIZE);
            }
        }

        private void drawRow(PDPageContentStream stream, Row row, float top, int pdfPage, String bodyLabel) throws IOException {
            float baseline = top - LINE_HEIGHT;
            drawText(stream, String.format(Locale.ROOT, "%02d", row.slot + 1), MARGIN, baseline, TEXT_SIZE);
            drawRight(stream, Integer.toString(pdfPage), pdfNumberRight, baseline, TEXT_SIZE);
            if (bodyLabel != null) {
                drawRight(stream, bodyLabel, paper.getWidth() - MARGIN, baseline, TEXT_SIZE);
            }
            for (String value : row.lines) {
                drawText(stream, value, TITLE_LEFT, baseline, TEXT_SIZE);
                baseline -= LINE_HEIGHT;
            }
        }

        private void line(PDPageContentStream stream, float y) throws IOException {
            stream.setStrokingColor(0.82f);
            stream.setLineWidth(0.4f);
            stream.moveTo(MARGIN, y);
            stream.lineTo(paper.getWidth() - MARGIN, y);
            stream.stroke();
        }

        private void drawRight(PDPageContentStream stream, String text, float x, float y, float size) throws IOException {
            drawText(stream, text, x - width(text, size), y, size);
        }

        private void drawText(PDPageContentStream stream, String text, float x, float y, float size) throws IOException {
            // 对开源字体的默认细字重添加轻量同色描边，改善纸面阅读。@author WangYunL
            stream.setStrokingColor(0.15f);
            stream.setLineWidth(0.18f);
            stream.beginText();
            stream.setRenderingMode(RenderingMode.FILL_STROKE);
            stream.setFont(font, size);
            stream.newLineAtOffset(x, y);
            stream.showText(text);
            stream.endText();
        }

        private float width(String text, float size) throws IOException {
            return font.getStringWidth(text) * size / GLYPH_UNITS;
        }

        private void link(PDPage sheet, PDPage target, float bottom, float height) throws IOException {
            PDAnnotationLink annotation = new PDAnnotationLink();
            annotation.setRectangle(new PDRectangle(MARGIN, bottom, paper.getWidth() - 2 * MARGIN, height));
            PDBorderStyleDictionary border = new PDBorderStyleDictionary();
            border.setWidth(0);
            annotation.setBorderStyle(border);
            annotation.setDestination(PdfNavigationOutlines.fitPage(target));
            sheet.getAnnotations().add(annotation);
        }
    }

    /** 一个目录条目的换行和页面组编号在补页前确定。@author WangYunL */
    private static final class Row {
        private final int slot;
        private final List<String> lines;

        private Row(int slot, List<String> lines) {
            this.slot = slot;
            this.lines = lines;
        }

        private float height() {
            return lines.size() * LINE_HEIGHT + ROW_PADDING;
        }
    }
}
