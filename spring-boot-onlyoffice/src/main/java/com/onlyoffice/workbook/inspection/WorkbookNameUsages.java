package com.onlyoffice.workbook.inspection;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.SheetVisibility;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTCellFormula;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTDefinedName;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTDefinedNames;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** 在已保存的工作簿中查找一个名称的直接单元格公式引用。@author WangYunL */
final class WorkbookNameUsages {
    private static final int MAX_MATCHES = 2000;
    private static final int MAX_FORMULA_EXCERPT = 600;

    private WorkbookNameUsages() {
    }

    static Result find(XSSFWorkbook book, String revision, int number) {
        WorkbookDefinedNameInventory.Report inventory = WorkbookDefinedNameInventory.inspect(book, revision);
        if (number < 1 || number > inventory.entries.size()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "名称编号超出本次检查范围");
        }
        WorkbookDefinedNameInventory.Entry entry = inventory.entries.get(number - 1);
        if (entry.name.isEmpty() || entry.invalidScope) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "此名称或作用域无效，无法查找引用");
        }
        WorkbookNameFormulaMatch matcher = new WorkbookNameFormulaMatch(entry.name, entry.scope, "table".equals(entry.category),
            localScopes(book, entry.name));
        List<Usage> results = new ArrayList<>();
        for (int index = 0; index < book.getNumberOfSheets(); index++) {
            XSSFSheet sheet = book.getSheetAt(index);
            boolean locatable = book.getSheetVisibility(index) == SheetVisibility.VISIBLE;
            if (scan(sheet, matcher, locatable, results)) {
                return new Result(results, true);
            }
        }
        return new Result(results, false);
    }

    private static Set<String> localScopes(XSSFWorkbook book, String name) {
        Set<String> result = new HashSet<>();
        CTDefinedNames definitions = book.getCTWorkbook().getDefinedNames();
        if (definitions != null) {
            for (CTDefinedName item : definitions.getDefinedNameList()) {
                if (item.isSetLocalSheetId() && name.equalsIgnoreCase(item.getName())) {
                    long sheet = item.getLocalSheetId();
                    if (sheet >= 0 && sheet < book.getNumberOfSheets()) {
                        result.add(book.getSheetName((int) sheet).toLowerCase(Locale.ROOT));
                    }
                }
            }
        }
        return result;
    }

    private static boolean scan(XSSFSheet sheet, WorkbookNameFormulaMatch matcher, boolean locatable, List<Usage> results) {
        Map<Long, String> shared = matchingShared(sheet, matcher);
        for (Row row : sheet) {
            for (Cell cell : row) {
                CTCellFormula formula = ((XSSFCell) cell).getCTCell().getF();
                if (formula == null) {
                    continue;
                }
                String expression = Objects.toString(formula.getStringValue(), "");
                if (WorkbookFormulaInspection.shared(formula)) {
                    expression = shared.get(formula.getSi());
                } else if (!matcher.matches(expression, sheet.getSheetName())) {
                    continue;
                }
                if (expression == null) {
                    continue;
                }
                if (results.size() == MAX_MATCHES) {
                    return true;
                }
                results.add(new Usage(sheet.getSheetName(), cell.getAddress().formatAsString(), expression, locatable));
            }
        }
        return false;
    }

    /** 共享公式的名称标记在同一张表内保持一致，可以复用主公式的匹配。@author WangYunL */
    private static Map<Long, String> matchingShared(XSSFSheet sheet, WorkbookNameFormulaMatch matcher) {
        Map<Long, String> result = new HashMap<>(16);
        for (Row row : sheet) {
            for (Cell cell : row) {
                CTCellFormula formula = ((XSSFCell) cell).getCTCell().getF();
                if (WorkbookFormulaInspection.shared(formula)) {
                    String expression = Objects.toString(formula.getStringValue(), "");
                    if (!expression.isEmpty() && matcher.matches(expression, sheet.getSheetName())) {
                        result.putIfAbsent(formula.getSi(), expression);
                    }
                }
            }
        }
        return result;
    }

    /** 保存公式位置及表达式节选，隐藏工作表可审阅但不可自动跳转。@author WangYunL */
    static final class Usage {
        public final String sheet;
        public final String address;
        public final String formula;
        public final boolean locatable;

        private Usage(String sheet, String address, String expression, boolean locatable) {
            this.sheet = sheet;
            this.address = address;
            this.locatable = locatable;
            if (expression.length() > MAX_FORMULA_EXCERPT) {
                int end = Character.isHighSurrogate(expression.charAt(MAX_FORMULA_EXCERPT - 1))
                    ? MAX_FORMULA_EXCERPT - 1 : MAX_FORMULA_EXCERPT;
                formula = "=" + expression.substring(0, end) + "…";
            } else {
                formula = "=" + expression;
            }
        }
    }

    /** 截断状态区分没有命中与命中超过显示上限。@author WangYunL */
    static final class Result {
        public final List<Usage> usages;
        public final boolean truncated;

        private Result(List<Usage> usages, boolean truncated) {
            this.usages = usages;
            this.truncated = truncated;
        }
    }
}
