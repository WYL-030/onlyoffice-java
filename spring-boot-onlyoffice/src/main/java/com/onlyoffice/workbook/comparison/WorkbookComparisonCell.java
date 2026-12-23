package com.onlyoffice.workbook.comparison;

import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.FormulaError;
import org.apache.poi.xssf.usermodel.XSSFCell;

import java.math.BigDecimal;
import java.util.Objects;

/** 分别保存单元格的类型、内容、公式及显示值，读取公式缓存时不求值。@author WangYunL */
public final class WorkbookComparisonCell {
    static final String DATE_SYSTEM = "date-system";
    public final String type;
    public final String value;
    public final String formula;
    public final String display;
    public final String numberFormat;
    private final boolean date1904;

    private WorkbookComparisonCell(String type, String value, String formula, String display, String numberFormat) {
        this(type, value, formula, display, numberFormat, false);
    }

    private WorkbookComparisonCell(String type, String value, String formula, String display, String numberFormat, boolean date1904) {
        this.type = type;
        this.value = value;
        this.formula = formula;
        this.display = display;
        this.numberFormat = numberFormat;
        this.date1904 = date1904;
    }

    public static WorkbookComparisonCell read(XSSFCell cell, DataFormatter formatter) {
        if (cell == null || cell.getCellType() == CellType.BLANK) {
            return null;
        }
        CellType type = cell.getCellType();
        if (type != CellType.FORMULA) {
            return data(cell, type, null, formatter);
        }
        String formula = "=" + cell.getCellFormula();
        CellType cached = cell.getCachedFormulaResultType();
        String stored = cell.getRawValue();
        boolean emptyWithoutText = stored != null && stored.isEmpty() && cached != CellType.STRING;
        if (stored == null || emptyWithoutText) {
            return new WorkbookComparisonCell("uncached", null, formula, null, null);
        }
        return data(cell, cached, formula, formatter);
    }

    private static WorkbookComparisonCell data(XSSFCell cell, CellType type, String formula, DataFormatter formatter) {
        switch (type) {
            case STRING:
                String text = cell.getStringCellValue();
                return new WorkbookComparisonCell("text", text, formula, null, null);
            case NUMERIC:
                String number = BigDecimal.valueOf(cell.getNumericCellValue()).stripTrailingZeros().toPlainString();
                return new WorkbookComparisonCell("number", number, formula, formatter.formatCellValue(cell),
                    cell.getCellStyle().getDataFormatString(), cell.getSheet().getWorkbook().isDate1904());
            case BOOLEAN:
                return new WorkbookComparisonCell("boolean", cell.getBooleanCellValue() ? "TRUE" : "FALSE", formula, null, null);
            case ERROR:
                return new WorkbookComparisonCell("error", FormulaError.forInt(cell.getErrorCellValue()).getString(), formula, null, null);
            default:
                return new WorkbookComparisonCell("uncached", null, formula, null, null);
        }
    }

    public static WorkbookComparisonCell structure(String value) {
        return value == null ? null : new WorkbookComparisonCell("structure", value, null, null, null);
    }

    /** 将外观属性作为独立差异载荷，不改变真正的单元格值、公式或数字格式。@author WangYunL */
    static WorkbookComparisonCell appearance(String summary) {
        return new WorkbookComparisonCell(WorkbookCellAppearance.KIND, summary, null, null, null);
    }

    /** 两侧同时变化时，公式优先；公式不变时归因于保存结果。@author WangYunL */
    public static String difference(WorkbookComparisonCell before, WorkbookComparisonCell after) {
        if (before == null) {
            return after == null ? null : "added";
        }
        if (after == null) {
            return "removed";
        }
        if (!Objects.equals(before.formula, after.formula)) {
            return "formula";
        }
        boolean sameValue = before.type.equals(after.type) && Objects.equals(before.value, after.value);
        if (!sameValue) {
            return before.formula == null ? "value" : "cached";
        }
        if (!Objects.equals(before.numberFormat, after.numberFormat)) {
            return "format";
        }
        if (!Objects.equals(before.display, after.display)) {
            // 序列值、公式及数字格式相同，仅日期基准改变显示时用独立类型说明原因。@author WangYunL
            return before.date1904 != after.date1904 && "number".equals(before.type) && DateUtil.isADateFormat(-1, before.numberFormat)
                ? DATE_SYSTEM : "format";
        }
        return null;
    }

    long textLength() {
        return (long) length(value) + length(formula) + length(display) + length(numberFormat);
    }

    private static int length(String text) {
        return text == null ? 0 : text.length();
    }
}
