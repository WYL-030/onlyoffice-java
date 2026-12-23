package com.onlyoffice.workbook.inspection;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTCellFormula;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 读取直接保存的 HYPERLINK 调用；只识别独立的文本参数，不计算表达式。@author WangYunL */
final class WorkbookHyperlinkFormula {
    static final String DYNAMIC = "公式目标需计算";
    static final String SOURCE_FORMULA = "链接公式";
    static final String ADDRESS_SHEET = "地址来源表";
    static final String ADDRESS_CELL = "地址来源格";
    private static final String EMPTY_TARGET = "公式目标为空";
    private static final int MAX_EXPRESSION = 8192;
    private static final Pattern CALL = Pattern.compile("^\\s*(?:=\\s*)?(?:_xlfn\\.)?HYPERLINK\\s*\\(", Pattern.CASE_INSENSITIVE);
    private static final Pattern LITERAL = Pattern.compile("\"(?<text>(?:[^\"]|\"\")*+)\"");
    private static final String DISPLAY = "显示文字";

    private WorkbookHyperlinkFormula() {
    }

    static WorkbookHyperlinkReader.Definition read(XSSFCell cell) {
        CTCellFormula saved = cell.getCTCell().getF();
        String formula = saved == null ? "" : saved.getStringValue();
        if (formula == null || formula.length() > MAX_EXPRESSION) {
            return null;
        }
        Matcher call = CALL.matcher(formula);
        if (!call.find()) {
            return null;
        }
        Arguments arguments = arguments(formula, call.end());
        if (arguments == null) {
            return null;
        }
        Map<String, String> fields = fields(cell, formula, arguments);
        CellRangeAddress range = new CellRangeAddress(cell.getRowIndex(), cell.getRowIndex(), cell.getColumnIndex(), cell.getColumnIndex());
        return new WorkbookHyperlinkReader.Definition(range, fields);
    }

    /** 跳过引号内的逗号和括号，保留第一个完整参数。@author WangYunL */
    private static Arguments arguments(String formula, int start) {
        int depth = 1;
        int separator = -1;
        for (int index = start; index < formula.length(); index++) {
            char symbol = formula.charAt(index);
            if (symbol == '"' || symbol == '\'') {
                index = WorkbookExternalFormula.quotedEnd(formula, index, symbol);
            } else if (symbol == '(') {
                depth++;
            } else if (symbol == ')' && --depth == 0) {
                if (!formula.substring(index + 1).trim().isEmpty()) {
                    return null;
                }
                int firstEnd = separator < 0 ? index : separator;
                String first = formula.substring(start, firstEnd).trim();
                String second = separator < 0 ? "" : formula.substring(separator + 1, index).trim();
                return new Arguments(first, second);
            } else if (symbol == ',' && depth == 1 && separator < 0) {
                separator = index;
            }
        }
        return null;
    }

    private static Map<String, String> fields(XSSFCell cell, String formula, Arguments arguments) {
        Map<String, String> result = new LinkedHashMap<>();
        result.put(SOURCE_FORMULA, formula);
        String address = literal(arguments.first);
        if (address == null) {
            address = savedAddress(cell.getSheet(), arguments.first, result);
        }
        if (address == null) {
            result.put(WorkbookHyperlinkReader.KIND, DYNAMIC);
            return result;
        }
        if (address.isEmpty()) {
            result.put(WorkbookHyperlinkReader.KIND, EMPTY_TARGET);
            return result;
        }
        boolean internal = address.startsWith("#");
        result.put(WorkbookHyperlinkReader.KIND, internal ? WorkbookHyperlinkReader.INTERNAL : WorkbookHyperlinkReader.EXTERNAL);
        result.put(internal ? WorkbookHyperlinkReader.LOCATION : WorkbookHyperlinkReader.LINK_TARGET, address);
        String caption = literal(arguments.second);
        if (caption != null) {
            result.put(DISPLAY, caption);
        }
        return result;
    }

    /** 直接读取同工作簿单格的文本值，不使用公式缓存。@author WangYunL */
    private static String savedAddress(XSSFSheet owner, String input, Map<String, String> fields) {
        XSSFWorkbook book = owner.getWorkbook();
        WorkbookNameReference reference = WorkbookNameReference.formulaCell(book, owner.getSheetName(), input);
        if (reference == null) {
            return null;
        }
        fields.put(ADDRESS_SHEET, reference.sheet);
        fields.put(ADDRESS_CELL, reference.address);
        CellReference at = new CellReference(reference.address);
        Row row = book.getSheet(reference.sheet).getRow(at.getRow());
        Cell value = row == null ? null : row.getCell(at.getCol());
        if (value == null || value.getCellType() == CellType.BLANK) {
            return "";
        }
        return value.getCellType() == CellType.STRING ? value.getStringCellValue() : null;
    }

    private static String literal(String argument) {
        Matcher match = LITERAL.matcher(argument);
        return match.matches() ? match.group("text").replace("\"\"", "\"") : null;
    }

    /** 只保留两个完整参数，不拆解参数内部表达式。@author WangYunL */
    private static final class Arguments {
        private final String first;
        private final String second;

        Arguments(String first, String second) {
            this.first = first;
            this.second = second;
        }
    }
}
