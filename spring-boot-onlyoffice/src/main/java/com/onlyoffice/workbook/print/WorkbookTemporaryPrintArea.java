package com.onlyoffice.workbook.print;

import com.fasterxml.jackson.databind.JsonNode;

import org.apache.poi.ss.SpreadsheetVersion;
import org.apache.poi.ss.util.CellRangeAddress;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTDefinedName;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTDefinedNames;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTWorkbook;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Locale;
import java.util.regex.Pattern;

/** 将用户选定的矩形写入打印快照的工作表级打印区域。@author WangYunL */
final class WorkbookTemporaryPrintArea {
    private static final String CELL = "\\$?[A-Za-z]{1,3}\\$?[1-9][0-9]{0,6}";
    private static final Pattern RECTANGLE = Pattern.compile(CELL + "(?::" + CELL + ")?");
    private static final String PRINT_AREA = "_xlnm.Print_Area";

    private WorkbookTemporaryPrintArea() {
    }

    static CellRangeAddress read(JsonNode input) {
        if (input.isMissingNode()) {
            return null;
        }
        if (!input.isTextual()) {
            throw invalidRange();
        }
        String text = input.textValue().trim();
        if (text.isEmpty()) {
            return null;
        }
        if (!RECTANGLE.matcher(text).matches()) {
            throw invalidRange();
        }
        try {
            CellRangeAddress range = CellRangeAddress.valueOf(text.toUpperCase(Locale.ROOT));
            range.validate(SpreadsheetVersion.EXCEL2007);
            return range;
        } catch (IllegalArgumentException failure) {
            throw invalidRange();
        }
    }

    /** 避免多地区域并存，只在临时工作簿片段替换目标表的打印区域。@author WangYunL */
    static void apply(CTWorkbook workbook, int sheetIndex, String sheetName, CellRangeAddress range) {
        CTDefinedNames names = workbook.isSetDefinedNames() ? workbook.getDefinedNames() : workbook.addNewDefinedNames();
        for (int index = names.sizeOfDefinedNameArray() - 1; index >= 0; index--) {
            CTDefinedName existing = names.getDefinedNameArray(index);
            if (existing.isSetLocalSheetId() && sheetIndex == existing.getLocalSheetId() && PRINT_AREA.equalsIgnoreCase(existing.getName())) {
                names.removeDefinedName(index);
            }
        }
        CTDefinedName area = names.addNewDefinedName();
        area.setName(PRINT_AREA);
        area.setLocalSheetId(sheetIndex);
        area.setStringValue(range.formatAsString(sheetName, true));
    }

    private static ResponseStatusException invalidRange() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "请输入当前工作表的有效矩形范围，例如 B2:F20");
    }
}
