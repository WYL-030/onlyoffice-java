package com.onlyoffice.workbook.inspection.validation;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** 只编译能凭保存字面值判断的规则，不计算工作簿公式。@author WangYunL */
final class WorkbookValidationValueRule {
    private static final String BETWEEN = "between";
    private static final String NOT_BETWEEN = "notBetween";
    private static final String WHOLE = "whole";
    private static final String DECIMAL = "decimal";
    private static final String DATE = "date";
    private static final String TIME = "time";
    private static final String TEXT_LENGTH = "textLength";
    private static final String LIST = "list";
    private static final String QUOTE = "\"";
    private static final int MIN_LIST_LITERAL = 3;
    private static final int MAX_NUMBER_LENGTH = 128;
    private static final int MAX_LIST_LENGTH = 8192;
    private static final Pattern NUMBER = Pattern.compile("[+-]?(?:\\d+(?:\\.\\d*)?|\\.\\d+)(?:[Ee][+-]?\\d+)?");
    private static final Set<String> OPERATORS = new HashSet<>(Arrays.asList(BETWEEN, NOT_BETWEEN, "equal", "notEqual",
        "greaterThan", "greaterThanOrEqual", "lessThan", "lessThanOrEqual"));
    private static final Set<String> CONSTANT_TYPES = new HashSet<>(Arrays.asList(WHOLE, DECIMAL, DATE, TIME, TEXT_LENGTH));
    private final String type;
    private final String operator;
    private final double first;
    private final double second;
    private final Set<String> options;

    private WorkbookValidationValueRule(String type, String operator, double first, double second, Set<String> options) {
        this.type = type;
        this.operator = operator;
        this.first = first;
        this.second = second;
        this.options = options;
    }

    static WorkbookValidationValueRule from(String type, String operator, String first, String second, String extendedList,
                                            WorkbookValidationListSources sources) {
        if (LIST.equals(type)) {
            return list(first, extendedList, sources);
        }
        if (!CONSTANT_TYPES.contains(type) || !OPERATORS.contains(operator)) {
            return null;
        }
        double low = number(first);
        boolean two = BETWEEN.equals(operator) || NOT_BETWEEN.equals(operator);
        double high = two ? number(second) : low;
        return Double.isFinite(low) && Double.isFinite(high)
            ? new WorkbookValidationValueRule(type, operator, low, high, Collections.emptySet()) : null;
    }

    private static WorkbookValidationValueRule list(String value, String extended, WorkbookValidationListSources sources) {
        if (!extended.isEmpty() || value.length() > MAX_LIST_LENGTH) {
            return null;
        }
        if (!value.startsWith(QUOTE)) {
            Set<String> options = sources.resolve(value);
            return options.isEmpty() ? null : new WorkbookValidationValueRule(LIST, "", 0, 0, options);
        }
        if (!value.endsWith(QUOTE) || value.length() < MIN_LIST_LITERAL) {
            return null;
        }
        String list = value.substring(1, value.length() - 1);
        if (list.contains(QUOTE)) {
            return null;
        }
        List<String> terms = Arrays.asList(list.split(",", -1));
        Set<String> options = terms.stream().map(term -> term.toLowerCase(Locale.ROOT)).collect(Collectors.toSet());
        return new WorkbookValidationValueRule(LIST, "", 0, 0, options);
    }

    private static double number(String value) {
        return value.length() <= MAX_NUMBER_LENGTH && NUMBER.matcher(value).matches() ? Double.parseDouble(value) : Double.NaN;
    }

    /** 以已保存的值类型判断，不采用显示格式或重新计算。@author WangYunL */
    String problem(Cell cell) {
        switch (type) {
            case LIST:
                return options.contains(cell.getStringCellValue().toLowerCase(Locale.ROOT)) ? "" : "文本不在保存的下拉选项中";
            case TEXT_LENGTH:
                return inRange(cell.getStringCellValue().length()) ? "" : "文本长度不符合保存的条件";
            default:
                return numericProblem(cell);
        }
    }

    private String numericProblem(Cell cell) {
        if (cell.getCellType() != CellType.NUMERIC) {
            return DATE.equals(type) || TIME.equals(type) ? "保存值不是数字序列值" : "保存值不是数字";
        }
        double number = cell.getNumericCellValue();
        if (WHOLE.equals(type) && Double.compare(Math.rint(number), number) != 0) {
            return "保存值不是整数";
        }
        if (inRange(number)) {
            return "";
        }
        return DATE.equals(type) || TIME.equals(type) ? "保存的序列值不符合日期或时间条件" : "数值不符合保存的条件";
    }

    boolean supportsValue(Cell cell) {
        CellType value = cell.getCellType();
        if (TEXT_LENGTH.equals(type)) {
            return value == CellType.STRING && stableLength(cell.getStringCellValue());
        }
        return value != CellType.FORMULA && value != CellType.ERROR && (!LIST.equals(type) || value == CellType.STRING);
    }

    /** 不同表格兼容方式对代理对计数不同；只交付两种口径结果一致的长度判断。@author WangYunL */
    private boolean stableLength(String text) {
        int units = text.length();
        int codePoints = text.codePointCount(0, units);
        return inRange(units) == inRange(codePoints);
    }

    private boolean inRange(double number) {
        switch (operator) {
            case BETWEEN: return number >= first && number <= second;
            case NOT_BETWEEN: return number < first || number > second;
            case "equal": return number <= first && number >= first;
            case "notEqual": return number < first || number > first;
            case "greaterThan": return number > first;
            case "greaterThanOrEqual": return number >= first;
            case "lessThan": return number < first;
            case "lessThanOrEqual": return number <= first;
            default: return false;
        }
    }
}
