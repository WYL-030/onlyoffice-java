package com.onlyoffice.workbook.print;

import com.fasterxml.jackson.databind.JsonNode;

import org.apache.poi.ss.formula.SheetNameFormatter;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.XSSFChartSheet;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTDefinedName;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTDefinedNames;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTPane;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTSheetView;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTWorkbook;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTWorksheet;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.STPaneState;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** 将两轴打印标题设置映射为工作表级 _xlnm.Print_Titles。@author WangYunL */
final class WorkbookPrintTitles {
    private static final String PRINT_TITLES = "_xlnm.Print_Titles";
    private static final String NONE = "none";
    private static final String FIRST = "first";
    private static final String FROZEN = "frozen";
    private final String rows;
    private final String columns;

    private WorkbookPrintTitles(String rows, String columns) {
        this.rows = rows;
        this.columns = columns;
    }

    static WorkbookPrintTitles read(JsonNode request) {
        String rows = option(request.path("repeatRows"));
        String columns = option(request.path("repeatColumns"));
        return rows == null && columns == null ? null : new WorkbookPrintTitles(rows, columns);
    }

    private static String option(JsonNode node) {
        if (node.isMissingNode()) {
            return null;
        }
        String value = node.asText();
        boolean recognized = NONE.equals(value) || FIRST.equals(value) || FROZEN.equals(value);
        if (!node.isTextual() || !recognized) {
            throw invalid("请选择有效的重复打印标题设置");
        }
        return value;
    }

    void apply(CTWorkbook book, int index, XSSFSheet sheet) {
        if (sheet instanceof XSSFChartSheet) {
            throw invalid("图表工作表不支持设置重复打印标题");
        }
        String sheetPrefix = SheetNameFormatter.format(sheet.getSheetName()) + "!";
        String rowTitle = range(sheet, rows, true);
        String columnTitle = range(sheet, columns, false);
        String rowFormula = rowTitle.isEmpty() ? "" : sheetPrefix + rowTitle;
        String columnFormula = columnTitle.isEmpty() ? "" : sheetPrefix + columnTitle;
        String formula = rowFormula.isEmpty() || columnFormula.isEmpty() ? rowFormula + columnFormula : columnFormula + ',' + rowFormula;
        applyName(book, index, formula);
    }

    private static String range(XSSFSheet sheet, String choice, boolean rows) {
        if (choice == null) {
            CellRangeAddress saved = rows ? sheet.getRepeatingRows() : sheet.getRepeatingColumns();
            if (saved == null) {
                return "";
            }
            return rows ? rowRange(saved.getFirstRow(), saved.getLastRow()) : colRange(saved.getFirstColumn(), saved.getLastColumn());
        }
        if (NONE.equals(choice)) {
            return "";
        }
        int count = FIRST.equals(choice) ? 1 : frozen(sheet, rows);
        if (count <= 0) {
            return "";
        }
        return rows ? rowRange(0, count - 1) : colRange(0, count - 1);
    }

    private static int frozen(XSSFSheet sheet, boolean rows) {
        CTWorksheet xml = sheet.getCTWorksheet();
        if (!xml.isSetSheetViews() || xml.getSheetViews().sizeOfSheetViewArray() == 0) {
            return 0;
        }
        CTSheetView view = xml.getSheetViews().getSheetViewList().stream().filter(item -> item.getWorkbookViewId() == 0).findFirst()
            .orElseGet(() -> xml.getSheetViews().getSheetViewArray(0));
        CTPane pane = view.getPane();
        if (pane == null) {
            return 0;
        }
        boolean frozen = STPaneState.FROZEN.equals(pane.getState()) || STPaneState.FROZEN_SPLIT.equals(pane.getState());
        return frozen ? (int) (rows ? pane.getYSplit() : pane.getXSplit()) : 0;
    }

    private static String rowRange(int first, int last) {
        return "$" + (first + 1) + ":$" + (last + 1);
    }

    private static String colRange(int first, int last) {
        return "$" + CellReference.convertNumToColString(first) + ":$" + CellReference.convertNumToColString(last);
    }

    private static void applyName(CTWorkbook book, int sheet, String formula) {
        if (!book.isSetDefinedNames() && formula.isEmpty()) {
            return;
        }
        CTDefinedNames names = book.isSetDefinedNames() ? book.getDefinedNames() : book.addNewDefinedNames();
        for (int index = names.sizeOfDefinedNameArray() - 1; index >= 0; index--) {
            CTDefinedName name = names.getDefinedNameArray(index);
            if (name.isSetLocalSheetId() && name.getLocalSheetId() == sheet && PRINT_TITLES.equalsIgnoreCase(name.getName())) {
                names.removeDefinedName(index);
            }
        }
        if (!formula.isEmpty()) {
            CTDefinedName name = names.addNewDefinedName();
            name.setName(PRINT_TITLES);
            name.setLocalSheetId(sheet);
            name.setStringValue(formula);
        }
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
