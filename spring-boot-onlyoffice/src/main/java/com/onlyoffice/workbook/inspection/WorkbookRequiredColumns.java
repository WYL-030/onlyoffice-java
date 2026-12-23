package com.onlyoffice.workbook.inspection;

import com.onlyoffice.workbook.xml.WorkbookRuleXml;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFRow;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 只读检查显式选定的必填列，不依赖工作簿中的数据验证规则。@author WangYunL */
final class WorkbookRequiredColumns {
    private static final long MAX_CHECKS = 50000;
    private static final String MISSING = "missing";
    private static final String ERROR = "error";
    private static final String UNCACHED = "uncached";

    private WorkbookRequiredColumns() {
    }

    static Report inspect(XSSFWorkbook book, String sheet, String definition, String required, boolean header, boolean includeEmpty) {
        XSSFSheet source = book.getSheetAt(WorkbookRuleXml.requireSheet(book, sheet));
        CellRangeAddress range = WorkbookColumnCheckRange.range(definition);
        Set<Integer> columns = WorkbookColumnCheckRange.columns(required, range);
        int start = range.getFirstRow() + (header ? 1 : 0);
        if ((long) (range.getLastRow() - start + 1) * columns.size() > MAX_CHECKS) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "必填单元格检查超过 50000 个，请缩小范围或减少必填列");
        }
        Report report = new Report(source.getSheetName(), range.formatAsString());
        Map<Integer, Map<Integer, CellRangeAddress>> merges = mergedCells(source, range, columns, start);
        for (int row = start; row <= range.getLastRow(); row++) {
            if (!includeEmpty && empty(source.getRow(row), range)) {
                report.skippedRows++;
                continue;
            }
            report.checkedRows++;
            int earlier = report.issues.size();
            checkRow(source, row, columns, merges.get(row), report);
            if (report.issues.size() > earlier) {
                report.problemRows++;
            }
        }
        return report;
    }

    /** 只为本次检查会用到的坐标建立合并区域索引。@author WangYunL */
    private static Map<Integer, Map<Integer, CellRangeAddress>> mergedCells(XSSFSheet sheet, CellRangeAddress range, Set<Integer> columns, int start) {
        Map<Integer, Map<Integer, CellRangeAddress>> result = new HashMap<>(16);
        for (CellRangeAddress merge : sheet.getMergedRegions()) {
            int first = Math.max(start, merge.getFirstRow());
            int last = Math.min(range.getLastRow(), merge.getLastRow());
            for (Integer column : columns) {
                if (column < merge.getFirstColumn() || column > merge.getLastColumn()) {
                    continue;
                }
                for (int row = first; row <= last; row++) {
                    result.computeIfAbsent(row, ignored -> new HashMap<>(columns.size())).putIfAbsent(column, merge);
                }
            }
        }
        return result;
    }

    private static void checkRow(XSSFSheet sheet, int row, Set<Integer> columns, Map<Integer, CellRangeAddress> merges, Report report) {
        for (Integer column : columns) {
            CellRangeAddress merge = merges == null ? null : merges.get(column);
            int sourceRow = merge == null ? row : merge.getFirstRow();
            int sourceColumn = merge == null ? column : merge.getFirstColumn();
            XSSFRow owner = sheet.getRow(sourceRow);
            String kind = issue(owner == null ? null : owner.getCell(sourceColumn));
            if (!kind.isEmpty()) {
                String address = new CellReference(row, column).formatAsString();
                String anchor = merge == null ? "" : new CellReference(sourceRow, sourceColumn).formatAsString();
                report.issues.add(new Issue(address, kind, anchor));
            }
        }
    }

    private static boolean empty(XSSFRow row, CellRangeAddress range) {
        if (row != null) {
            for (Cell cell : row) {
                if (range.isInRange(cell.getRowIndex(), cell.getColumnIndex()) && !blank(cell, cell.getCellType())) {
                    return false;
                }
            }
        }
        return true;
    }

    /** 已保存的空值定义同时用于列值分布。@author WangYunL */
    static boolean blank(Cell cell, CellType type) {
        return type == CellType.BLANK || (type == CellType.STRING
            && cell.getStringCellValue().codePoints().allMatch(c -> Character.isWhitespace(c) || Character.isSpaceChar(c)));
    }

    /** 区分公式未保存结果与保存了空字符串，数字零和布尔值均有效。@author WangYunL */
    private static String issue(XSSFCell cell) {
        if (cell == null) {
            return MISSING;
        }
        CellType type = cell.getCellType();
        if (type == CellType.FORMULA) {
            type = cell.getCachedFormulaResultType();
            if (cacheMissing(cell, type)) {
                return UNCACHED;
            }
        }
        if (type == CellType.ERROR) {
            return ERROR;
        }
        return blank(cell, type) ? MISSING : "";
    }

    /** 字符串可以明确缓存为空，其它公式类型的空缓存视为缺失。@author WangYunL */
    static boolean cacheMissing(XSSFCell cell, CellType type) {
        String stored = cell.getRawValue();
        boolean allowsEmptyResult = type == CellType.STRING;
        return stored == null || (stored.isEmpty() && !allowsEmptyResult);
    }

    /** 每条问题附带按原稿坐标定位的地址，合并时给出左上角。@author WangYunL */
    static final class Issue {
        public final String address;
        public final String kind;
        public final String anchor;

        private Issue(String address, String kind, String anchor) {
            this.address = address;
            this.kind = kind;
            this.anchor = anchor;
        }
    }

    /** 报告同时记录实际检查、跳过以及含问题的行数。@author WangYunL */
    static final class Report {
        public final String sheet;
        public final String range;
        public final List<Issue> issues = new ArrayList<>();
        public int checkedRows;
        public int skippedRows;
        public int problemRows;

        private Report(String sheet, String range) {
            this.sheet = sheet;
            this.range = range;
        }
    }
}
