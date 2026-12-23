package com.onlyoffice.workbook.print;

import com.fasterxml.jackson.databind.JsonNode;

import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTPageSetUpPr;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTPageSetup;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTSheetPr;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTWorksheet;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.STOrientation;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.WorksheetDocument;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** 解析临时打印版式，仅修改用于转换的目标表 XML 副本。@author WangYunL */
public final class WorkbookTemporaryPrintLayout {
    private static final String ONE_PAGE_WIDE = "onePageWide";
    private static final String ACTUAL_SIZE = "actualSize";
    private static final String PORTRAIT = "portrait";
    private static final String LANDSCAPE = "landscape";
    private static final int ACTUAL_PERCENT = 100;
    private final Integer paper;
    private final String orientation;
    private final String scaling;
    final WorkbookPrintTitles titles;

    private WorkbookTemporaryPrintLayout(Integer paper, String orientation, String scaling, WorkbookPrintTitles titles) {
        this.paper = paper;
        this.orientation = orientation;
        this.scaling = scaling;
        this.titles = titles;
    }

    static WorkbookTemporaryPrintLayout read(JsonNode request) {
        Integer paper = paperCode(option(request, "paper"));
        String direction = option(request, "orientation");
        String scale = option(request, "scaling");
        WorkbookPrintTitles titles = WorkbookPrintTitles.read(request);
        if (direction != null && !PORTRAIT.equals(direction) && !LANDSCAPE.equals(direction)) {
            throw invalid("请选择有效的临时纸张方向");
        }
        if (scale != null && !ONE_PAGE_WIDE.equals(scale) && !ACTUAL_SIZE.equals(scale)) {
            throw invalid("请选择有效的临时缩放方式");
        }
        return paper == null && direction == null && scale == null && titles == null
            ? null : new WorkbookTemporaryPrintLayout(paper, direction, scale, titles);
    }

    /** 打印标题属于工作簿定义名称，只有页面设置需要替换工作表部件。@author WangYunL */
    boolean hasPageSetup() {
        return paper != null || orientation != null || scaling != null;
    }

    private static String option(JsonNode request, String key) {
        JsonNode value = request.path(key);
        if (value.isMissingNode()) {
            return null;
        }
        if (!value.isTextual()) {
            throw invalid("临时版式选项格式无效");
        }
        return value.textValue();
    }

    private static Integer paperCode(String option) {
        if (option == null) {
            return null;
        }
        switch (option) {
            case "A3": return 8;
            case "A4": return 9;
            case "A5": return 11;
            case "Letter": return 1;
            default: throw invalid("请选择有效的临时纸型");
        }
    }

    WorksheetDocument copy(CTWorksheet source) {
        WorksheetDocument document = WorksheetDocument.Factory.newInstance();
        document.setWorksheet(source);
        CTWorksheet sheet = document.getWorksheet();
        CTPageSetup setup = sheet.isSetPageSetup() ? sheet.getPageSetup() : sheet.addNewPageSetup();
        if (paper != null) {
            setup.setPaperSize(paper);
            if (setup.isSetPaperWidth()) {
                setup.unsetPaperWidth();
            }
            if (setup.isSetPaperHeight()) {
                setup.unsetPaperHeight();
            }
        }
        if (orientation != null) {
            setup.setOrientation(STOrientation.Enum.forString(orientation));
        }
        if (scaling != null) {
            applyScaling(sheet, setup);
        }
        return document;
    }

    /** 一页宽使用自动高度，实际大小关闭按页适应。@author WangYunL */
    private void applyScaling(CTWorksheet sheet, CTPageSetup setup) {
        CTSheetPr props = sheet.isSetSheetPr() ? sheet.getSheetPr() : sheet.addNewSheetPr();
        CTPageSetUpPr fit = props.isSetPageSetUpPr() ? props.getPageSetUpPr() : props.addNewPageSetUpPr();
        boolean onePageWide = ONE_PAGE_WIDE.equals(scaling);
        fit.setFitToPage(onePageWide);
        if (onePageWide) {
            setup.setFitToWidth(1);
            setup.setFitToHeight(0);
        } else {
            setup.setScale(ACTUAL_PERCENT);
        }
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
