package com.onlyoffice.workbook.inspection.validation;

import com.onlyoffice.workbook.inspection.WorkbookNameReference;
import com.onlyoffice.workbook.xml.WorkbookRuleXml;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFName;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** 只解析工作簿内绝对区域和直接名称，遇到动态或非文本来源时整条规则跳过。@author WangYunL */
final class WorkbookValidationListSources {
    private static final int MAX_SOURCE_LENGTH = 512;
    private static final int MAX_OPTION_TEXT = 4096;
    private static final int MAX_RANGE_CELLS = 4096;
    private static final int MAX_TOTAL_CELLS = 80_000;
    private static final Pattern NAME = Pattern.compile("[\\p{L}_\\\\][\\p{L}\\p{N}_.\\\\]{0,254}");
    private final XSSFWorkbook book;
    private final String owner;
    private final int ownerIndex;
    private final Catalog catalog;

    WorkbookValidationListSources(XSSFSheet sheet, Catalog catalog) {
        book = sheet.getWorkbook();
        owner = sheet.getSheetName();
        ownerIndex = book.getSheetIndex(sheet);
        this.catalog = catalog;
    }

    Set<String> resolve(String definition) {
        if (definition.length() > MAX_SOURCE_LENGTH) {
            return Collections.emptySet();
        }
        WorkbookNameReference source = WorkbookNameReference.direct(book, owner, definition);
        if (source == null && NAME.matcher(definition).matches()) {
            source = named(definition);
        }
        if (source == null) {
            return Collections.emptySet();
        }
        WorkbookNameReference reference = source;
        return catalog.cached.computeIfAbsent(reference.sheet + "!" + reference.address, ignored -> read(reference));
    }

    /** 工作表级定义覆盖同名工作簿级定义，名称公式只允许直接区域。@author WangYunL */
    private WorkbookNameReference named(String definition) {
        XSSFName global = null;
        for (XSSFName candidate : book.getNames(definition)) {
            if (candidate.getSheetIndex() == ownerIndex) {
                return namedRange(candidate, owner);
            }
            if (candidate.getSheetIndex() < 0) {
                global = candidate;
            }
        }
        return global == null ? null : namedRange(global, null);
    }

    private WorkbookNameReference namedRange(XSSFName name, String scope) {
        String formula = name.getRefersToFormula();
        if (formula == null || formula.length() > MAX_SOURCE_LENGTH) {
            return null;
        }
        return WorkbookNameReference.direct(book, scope, WorkbookRuleXml.normalizeFormula(formula));
    }

    private Set<String> read(WorkbookNameReference source) {
        XSSFSheet sheet = book.getSheet(source.sheet);
        CellRangeAddress range = CellRangeAddress.valueOf(source.address);
        int rows = range.getLastRow() - range.getFirstRow() + 1;
        int columns = range.getLastColumn() - range.getFirstColumn() + 1;
        if (rows > 1 && columns > 1) {
            return Collections.emptySet();
        }
        int length = Math.max(rows, columns);
        if (length > MAX_RANGE_CELLS || length > catalog.remaining) {
            return Collections.emptySet();
        }
        catalog.remaining -= length;
        Set<String> options = new HashSet<>();
        for (int index = 0; index < length; index++) {
            Row row = sheet.getRow(range.getFirstRow() + (rows == 1 ? 0 : index));
            Cell cell = row == null ? null : row.getCell(range.getFirstColumn() + (columns == 1 ? 0 : index));
            if (!addOption(cell, options)) {
                return Collections.emptySet();
            }
        }
        return options;
    }

    private static boolean addOption(Cell cell, Set<String> options) {
        if (cell == null || cell.getCellType() == CellType.BLANK) {
            return true;
        }
        if (cell.getCellType() != CellType.STRING) {
            return false;
        }
        String value = cell.getStringCellValue();
        if (value.length() > MAX_OPTION_TEXT) {
            return false;
        }
        if (!value.isEmpty()) {
            options.add(value.toLowerCase(Locale.ROOT));
        }
        return true;
    }

    /** 全工作簿一次检查共享选项缓存和读取限额。@author WangYunL */
    static final class Catalog {
        private final Map<String, Set<String>> cached = new HashMap<>();
        private int remaining = MAX_TOTAL_CELLS;
    }
}
