package com.onlyoffice.workbook.inspection;

import com.onlyoffice.workbook.xml.WorkbookRuleXml;

import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFRow;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** 对指定的一行检查表头结构及已保存值，重复判断使用未截断的名称。@author WangYunL */
final class WorkbookHeaderInspection {
    private static final int MAX_COLUMNS = 512;
    private static final int MAX_RANGE_LENGTH = 24;
    private static final int MAX_RANGE_PARTS = 2;
    private static final int MAX_LABEL = 240;
    private static final Pattern SPACES = Pattern.compile("[\\s\\p{Z}]+", Pattern.UNICODE_CHARACTER_CLASS);

    private WorkbookHeaderInspection() {
    }

    static Report inspect(XSSFWorkbook book, String sheet, String definition) {
        XSSFSheet source = book.getSheetAt(WorkbookRuleXml.requireSheet(book, sheet));
        CellRangeAddress range = range(definition);
        Map<Integer, CellRangeAddress> merged = mergedColumns(source, range);
        XSSFRow row = source.getRow(range.getFirstRow());
        DataFormatter formatter = new DataFormatter(Locale.ROOT);
        formatter.setUseCachedValuesForFormulaCells(true);
        List<Entry> entries = new ArrayList<>();
        Map<String, List<Entry>> names = new LinkedHashMap<>();
        for (int column = range.getFirstColumn(); column <= range.getLastColumn(); column++) {
            XSSFCell cell = row == null ? null : row.getCell(column);
            Entry entry = new Entry(range.getFirstRow(), column, merged.get(column));
            String key = inspectCell(entry, cell, formatter);
            if (!key.isEmpty()) {
                names.computeIfAbsent(key, ignored -> new ArrayList<>()).add(entry);
            }
            entries.add(entry);
        }
        markDuplicates(names);
        return new Report(source.getSheetName(), range.formatAsString(), entries);
    }

    private static CellRangeAddress range(String definition) {
        if (definition.length() > MAX_RANGE_LENGTH) {
            throw invalidRange();
        }
        String[] parts = definition.split(":", -1);
        if (parts.length > MAX_RANGE_PARTS) {
            throw invalidRange();
        }
        CellReference start = WorkbookRuleXml.requireCell(parts[0]);
        CellReference end = parts.length == 1 ? start : WorkbookRuleXml.requireCell(parts[1]);
        boolean reversed = end.getCol() < start.getCol();
        if (reversed || start.getRow() != end.getRow() || end.getCol() - start.getCol() >= MAX_COLUMNS) {
            throw invalidRange();
        }
        return new CellRangeAddress(start.getRow(), start.getRow(), start.getCol(), end.getCol());
    }

    /** 合并区域覆盖到选定表头行时，记录区域且不误判被覆盖的子格为空。@author WangYunL */
    private static Map<Integer, CellRangeAddress> mergedColumns(XSSFSheet sheet, CellRangeAddress range) {
        Map<Integer, CellRangeAddress> result = new HashMap<>(range.getNumberOfCells());
        int row = range.getFirstRow();
        for (CellRangeAddress merge : sheet.getMergedRegions()) {
            if (row < merge.getFirstRow() || row > merge.getLastRow()) {
                continue;
            }
            int first = Math.max(range.getFirstColumn(), merge.getFirstColumn());
            int last = Math.min(range.getLastColumn(), merge.getLastColumn());
            for (int column = first; column <= last; column++) {
                result.putIfAbsent(column, merge);
            }
            if (result.size() == range.getNumberOfCells()) {
                break;
            }
        }
        return result;
    }

    private static String inspectCell(Entry entry, XSSFCell cell, DataFormatter formatter) {
        if (entry.covered) {
            return "";
        }
        CellType type = cell == null ? CellType.BLANK : cell.getCellType();
        if (type == CellType.FORMULA) {
            entry.issues.add("formula");
            String cached = cell.getRawValue();
            if (cached == null || cached.isEmpty()) {
                entry.issues.add("uncached");
                return "";
            }
            type = cell.getCachedFormulaResultType();
        }
        String display = cell == null ? "" : formatter.formatCellValue(cell);
        entry.label = excerpt(display);
        if (type == CellType.ERROR) {
            entry.issues.add("error");
            return "";
        }
        String key = SPACES.matcher(Normalizer.normalize(display, Normalizer.Form.NFKC)).replaceAll(" ").trim().toLowerCase(Locale.ROOT);
        if (key.isEmpty()) {
            entry.issues.add("missing");
        }
        return key;
    }

    private static void markDuplicates(Map<String, List<Entry>> names) {
        for (List<Entry> group : names.values()) {
            if (group.size() > 1) {
                List<String> addresses = group.stream().map(entry -> entry.address).collect(Collectors.toList());
                for (Entry entry : group) {
                    entry.issues.add("duplicate");
                    entry.duplicates = addresses;
                }
            }
        }
    }

    private static String excerpt(String value) {
        return value.codePointCount(0, value.length()) > MAX_LABEL
            ? value.substring(0, value.offsetByCodePoints(0, MAX_LABEL)) + "…" : value;
    }

    private static ResponseStatusException invalidRange() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "请输入同一行从左到右的表头范围，例如 A4:G4，最多 512 列");
    }

    /** 保持一列一行，状态可同时包含合并、公式或重复等多种问题。@author WangYunL */
    static final class Entry {
        public final String address;
        public final String merge;
        public final List<String> issues = new ArrayList<>();
        public List<String> duplicates;
        public String label = "";
        private final boolean covered;

        private Entry(int row, int column, CellRangeAddress merged) {
            address = new CellReference(row, column).formatAsString();
            merge = merged == null ? "" : merged.formatAsString();
            covered = merged != null && (merged.getFirstColumn() != column || merged.getFirstRow() != row);
            if (merged != null) {
                issues.add("merged");
            }
        }
    }

    /** 报告绑定上游校验的工作簿版本，范围使用规范化单元格地址。@author WangYunL */
    static final class Report {
        public final String sheet;
        public final String range;
        public final List<Entry> entries;

        private Report(String sheet, String range, List<Entry> entries) {
            this.sheet = sheet;
            this.range = range;
            this.entries = entries;
        }
    }
}
