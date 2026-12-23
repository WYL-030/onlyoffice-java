package com.onlyoffice.workbook.inspection;

import com.onlyoffice.workbook.comparison.WorkbookComparison;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTCell;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTCellFormula;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.STCellFormulaType;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.STCellType;

import java.util.HashMap;
import java.util.Map;

/** 从 XLSX 读取公式表达式、静态依赖和保存值。@author WangYunL */
public final class WorkbookFormulaInspection {
    private static final String BROKEN_REFERENCE = "#REF!";
    private static final int FORMULA_LIMIT = 440;
    private static final int SHARED_FORMULA_CAPACITY = 16;
    private static final String MISSING_ERROR_CODE = "错误值缺少代码";
    private static final char APOSTROPHE = '\'';
    private static final char QUOTE = '"';
    private static final char OPEN = '[';
    private static final char CLOSE = ']';
    private final WorkbookFormulaReport result;
    private final WorkbookExternalSources sources;

    private WorkbookFormulaInspection(XSSFWorkbook book, String revision) {
        result = new WorkbookFormulaReport(revision);
        sources = WorkbookExternalSources.read(book);
    }

    static WorkbookFormulaReport inspect(XSSFWorkbook book, String revision) {
        WorkbookComparison.checkWorkbook(book);
        WorkbookFormulaInspection inspection = new WorkbookFormulaInspection(book, revision);
        for (int number = 0; number < book.getNumberOfSheets(); number++) {
            inspection.inspectSheet(book.getSheetAt(number), number, book.getSheetVisibility(number).name());
        }
        return inspection.result;
    }

    private void inspectSheet(XSSFSheet sheet, int index, String visibility) {
        WorkbookFormulaReport.Sheet summary = new WorkbookFormulaReport.Sheet(index, sheet.getSheetName(), visibility);
        result.sheets.add(summary);
        Map<Long, Shared> shared = sharedFormulas(sheet);
        for (Row row : sheet) {
            for (Cell cell : row) {
                inspectCell((XSSFCell) cell, summary, shared);
            }
        }
    }

    /** 文件中只保存一次的共享公式文本可用于检查各从属单元格的静态引用。@author WangYunL */
    private Map<Long, Shared> sharedFormulas(XSSFSheet sheet) {
        Map<Long, Shared> shared = new HashMap<>(SHARED_FORMULA_CAPACITY);
        for (Row row : sheet) {
            for (Cell cell : row) {
                CTCellFormula formula = ((XSSFCell) cell).getCTCell().getF();
                if (shared(formula) && !text(formula.getStringValue()).isEmpty()) {
                    String expression = formula.getStringValue();
                    shared.putIfAbsent(formula.getSi(), new Shared(cell.getAddress().formatAsString(), expression,
                        hasBrokenReference(expression), external(expression)));
                }
            }
        }
        return shared;
    }

    private void inspectCell(XSSFCell cell, WorkbookFormulaReport.Sheet sheet, Map<Long, Shared> shared) {
        CTCell stored = cell.getCTCell();
        CTCellFormula formula = stored.getF();
        boolean hasFormula = formula != null;
        boolean isError = STCellType.E.equals(stored.getT());
        if (!hasFormula && !isError) {
            return;
        }
        if (hasFormula) {
            sheet.inspectedFormulas++;
        }
        String expression = hasFormula ? text(formula.getStringValue()) : "";
        Shared base = expression.isEmpty() && shared(formula) ? shared.get(formula.getSi()) : null;
        if (base != null) {
            expression = base.expression;
        }
        String value = text(stored.getV());
        String error = isError ? (value.isEmpty() ? MISSING_ERROR_CODE : excerpt(value)) : "";
        boolean uncached = hasFormula && !isError && withoutResult(stored, value);
        boolean reference = base == null ? hasBrokenReference(expression) : base.reference;
        String external = base == null ? external(expression) : base.external;
        if (reference || uncached || isError || !external.isEmpty()) {
            result.add(sheet, new WorkbookFormulaReport.Finding(sheet.index, cell.getAddress().formatAsString(),
                expression.isEmpty() ? "" : "=" + excerpt(expression), base == null ? "" : base.address, reference, error,
                hasFormula, uncached, external));
        }
    }

    /** 检查和数值副本共用缓存缺失口径，显式保存的空字符串仍是结果。@author WangYunL */
    public static boolean withoutResult(CTCell cell, String value) {
        return !cell.isSetV() || (value.isEmpty() && !STCellType.STR.equals(cell.getT()));
    }

    static boolean shared(CTCellFormula formula) {
        return formula != null && STCellFormulaType.SHARED.equals(formula.getT()) && formula.isSetSi();
    }

    private String external(String expression) {
        StringBuilder labels = new StringBuilder();
        for (int slot : WorkbookExternalFormula.references(expression)) {
            WorkbookExternalSources.Source source = sources.lookup(slot);
            if (labels.length() > 0) {
                labels.append('\n');
            }
            labels.append('[').append(slot).append("] ")
                .append(source == null ? "外部工作簿关系缺失" : excerpt(source.sourceLabel()));
            if (labels.length() > FORMULA_LIMIT) {
                break;
            }
        }
        return excerpt(labels.toString());
    }

    /** 跳过字符串、带引号的表名与结构化列名，避免将其中的 #REF! 文本当作失效引用。@author WangYunL */
    public static boolean hasBrokenReference(String expression) {
        int brackets = 0;
        for (int index = 0; index < expression.length(); index++) {
            char token = expression.charAt(index);
            boolean quote = token == QUOTE || token == APOSTROPHE;
            if (token == APOSTROPHE && brackets > 0) {
                index++;
            } else if (brackets == 0 && quote) {
                index = WorkbookExternalFormula.quotedEnd(expression, index, token);
            } else if (token == OPEN) {
                brackets++;
            } else if (token == CLOSE && brackets > 0) {
                brackets--;
            } else if (brackets == 0 && token == '#' && expression.regionMatches(true, index, BROKEN_REFERENCE, 0, BROKEN_REFERENCE.length())) {
                return true;
            }
        }
        return false;
    }

    private static String text(String value) {
        return value == null ? "" : value;
    }

    private static String excerpt(String value) {
        if (value.length() <= FORMULA_LIMIT) {
            return value;
        }
        int end = Character.isHighSurrogate(value.charAt(FORMULA_LIMIT - 1)) ? FORMULA_LIMIT - 1 : FORMULA_LIMIT;
        return value.substring(0, end) + "…";
    }

    /** 保留共享公式的原始文本和真正存有表达式的地址。@author WangYunL */
    private static final class Shared {
        private final String address;
        private final String expression;
        private final boolean reference;
        private final String external;

        Shared(String address, String expression, boolean reference, String external) {
            this.address = address;
            this.expression = expression;
            this.reference = reference;
            this.external = external;
        }
    }
}
