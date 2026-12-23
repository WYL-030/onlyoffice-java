package com.onlyoffice.pdf.layout;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.pdf.copy.PdfCopyService;
import com.onlyoffice.pdf.page.PdfPagePlan;

import org.apache.pdfbox.pdmodel.common.PDRectangle;

import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** 读取合版纸张、网格及有序源页，保留重复页。@author WangYunL */
final class PdfNupRequest {
    private static final String ALL = "all";
    private static final String PORTRAIT = "portrait";
    private static final String LANDSCAPE = "landscape";
    private static final String GRID = "grid";
    private static final String BOOKLET = "booklet";
    private static final String LEFT = "left";
    private static final String RIGHT = "right";
    private static final int TWO_UP = 2;
    private static final int FOUR_UP = 4;
    private static final int SIX_UP = 6;
    private static final int NINE_UP = 9;
    private static final List<Integer> SIGNATURE_SHEETS = Arrays.asList(0, 2, 4, 8, 12);
    final Instant updatedAt;
    final List<Integer> pages;
    final int rows;
    final int columns;
    final PDRectangle paper;
    final boolean borders;
    final boolean booklet;
    final boolean rightBinding;
    final int signatureSheets;

    private PdfNupRequest(JsonNode request) {
        updatedAt = PdfCopyService.sourceVersion(request.path("sourceUpdatedAt").asText());
        String range = request.path("pages").textValue();
        if (range == null) {
            throw PdfPagePlan.invalid("请选择整份 PDF 或输入指定页码");
        }
        pages = ALL.equals(range) ? Collections.emptyList() : PdfPagePlan.parsePages(range, PdfPagePlan.MAX_PAGES);
        String orientation = request.path("orientation").asText();
        boolean landscape = LANDSCAPE.equals(orientation);
        if (!landscape && !PORTRAIT.equals(orientation)) {
            throw PdfPagePlan.invalid("请选择纵向或横向纸张");
        }
        PDRectangle upright = readPaper(request.path("paper").asText());
        paper = landscape ? new PDRectangle(upright.getHeight(), upright.getWidth()) : upright;
        JsonNode count = request.path("pagesPerSheet");
        if (!count.isIntegralNumber() || !count.canConvertToInt()) {
            throw PdfPagePlan.invalid("请选择每张 2、4、6 或 9 页");
        }
        int portraitColumns = portraitColumns(count.intValue());
        // 册子模式固定为横向两格，旧请求省略排版类型时继续按网格处理。@author WangYunL
        JsonNode layout = request.path("layout");
        booklet = BOOKLET.equals(layout.textValue());
        if (!layout.isMissingNode() && !booklet && !GRID.equals(layout.textValue())) {
            throw PdfPagePlan.invalid("请选择顺序排版或双面册子");
        }
        boolean landscapePair = landscape && count.intValue() == TWO_UP;
        if (booklet && !landscapePair) {
            throw PdfPagePlan.invalid("双面册子须使用横向纸张和每面两格");
        }
        rightBinding = booklet && readRightBinding(request.path("binding"));
        signatureSheets = readSignature(request.path("signatureSheets"), booklet);
        int portraitRows = count.intValue() / portraitColumns;
        columns = landscape ? portraitRows : portraitColumns;
        rows = landscape ? portraitColumns : portraitRows;
        JsonNode border = request.path("borders");
        if (!border.isBoolean()) {
            throw PdfPagePlan.invalid("网格边框选项必须为布尔值");
        }
        borders = border.booleanValue();
    }

    /** 旧请求省略时继续整册合成一帖，分帖设置仅适用于册子。@author WangYunL */
    private static int readSignature(JsonNode value, boolean booklet) {
        if (value.isMissingNode() || value.isNull()) {
            return 0;
        }
        if (!value.isIntegralNumber() || !value.canConvertToInt() || !SIGNATURE_SHEETS.contains(value.intValue())) {
            throw PdfPagePlan.invalid("请选择整册一帖，或每帖 2、4、8、12 张纸");
        }
        int sheets = value.intValue();
        if (!booklet && sheets > 0) {
            throw PdfPagePlan.invalid("分帖只适用于双面册子");
        }
        return sheets;
    }

    private static boolean readRightBinding(JsonNode binding) {
        if (binding.isMissingNode() || LEFT.equals(binding.textValue())) {
            return false;
        }
        if (RIGHT.equals(binding.textValue())) {
            return true;
        }
        throw PdfPagePlan.invalid("请选择册子的左侧或右侧装订");
    }

    static PdfNupRequest read(JsonNode request) {
        return new PdfNupRequest(request);
    }

    private static PDRectangle readPaper(String name) {
        switch (name) {
            case "a4":
                return PDRectangle.A4;
            case "letter":
                return PDRectangle.LETTER;
            default:
                throw PdfPagePlan.invalid("请选择 A4 或 Letter 纸张");
        }
    }

    private static int portraitColumns(int count) {
        switch (count) {
            case TWO_UP:
                return 1;
            case FOUR_UP:
            case SIX_UP:
                return 2;
            case NINE_UP:
                return 3;
            default:
                throw PdfPagePlan.invalid("请选择每张 2、4、6 或 9 页");
        }
    }
}
