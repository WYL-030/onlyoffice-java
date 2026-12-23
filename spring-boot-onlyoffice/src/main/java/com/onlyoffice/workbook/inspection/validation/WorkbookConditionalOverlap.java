package com.onlyoffice.workbook.inspection.validation;

import com.onlyoffice.workbook.comparison.WorkbookComparison;
import com.onlyoffice.workbook.xml.WorkbookRuleXml;

import org.apache.poi.ss.SpreadsheetVersion;
import org.apache.poi.ss.usermodel.SheetVisibility;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** 使用范围交集核对同表的条件格式规则，不枚举单元格或计算条件公式。@author WangYunL */
public final class WorkbookConditionalOverlap {
    private static final int MAX_PROBES = 250_000;
    private static final int MAX_RESULTS = 1000;
    private static final int MAX_TYPE_TEXT = 80;
    private final Report report = new Report();
    private int remaining = MAX_PROBES;

    private WorkbookConditionalOverlap() {
    }

    public static Report inspect(XSSFWorkbook book, String sheet) {
        WorkbookComparison.checkWorkbook(book);
        WorkbookConditionalOverlap inspection = new WorkbookConditionalOverlap();
        int first = sheet.isEmpty() ? 0 : WorkbookRuleXml.requireSheet(book, sheet);
        int end = sheet.isEmpty() ? book.getNumberOfSheets() : first + 1;
        for (int index = first; index < end; index++) {
            String name = book.getSheetName(index);
            boolean visible = book.getSheetVisibility(index) == SheetVisibility.VISIBLE;
            List<ScopedRule> rules = WorkbookConditionalFormatReader.read(book.getSheetAt(index)).stream()
                .map(ScopedRule::new).collect(Collectors.toList());
            if (!inspection.scan(rules, name, visible)) {
                inspection.report.truncated = true;
                break;
            }
        }
        return inspection.report;
    }

    private boolean scan(List<ScopedRule> rules, String sheet, boolean visible) {
        for (int left = 0; left < rules.size(); left++) {
            for (int right = left + 1; right < rules.size(); right++) {
                if (!compare(rules.get(left), rules.get(right), sheet, visible)) {
                    return false;
                }
                report.comparedPairs++;
            }
        }
        return true;
    }

    private boolean compare(ScopedRule left, ScopedRule right, String sheet, boolean visible) {
        Set<String> seen = new HashSet<>();
        for (CellRangeAddress first : left.ranges) {
            for (CellRangeAddress second : right.ranges) {
                if (--remaining < 0) {
                    return false;
                }
                CellRangeAddress overlap = intersection(first, second);
                if (overlap != null && seen.add(overlap.formatAsString())) {
                    if (report.entries.size() == MAX_RESULTS) {
                        return false;
                    }
                    report.entries.add(new Entry(sheet, visible, overlap, left.rule, right.rule));
                }
            }
        }
        return true;
    }

    /** 整行和整列的未指定边界转换为 XLSX 边界后再求交。@author WangYunL */
    private static CellRangeAddress intersection(CellRangeAddress first, CellRangeAddress second) {
        int rowStart = Math.max(0, Math.max(first.getFirstRow(), second.getFirstRow()));
        int colStart = Math.max(0, Math.max(first.getFirstColumn(), second.getFirstColumn()));
        int rowEnd = Math.min(bound(first.getLastRow(), SpreadsheetVersion.EXCEL2007.getLastRowIndex()),
            bound(second.getLastRow(), SpreadsheetVersion.EXCEL2007.getLastRowIndex()));
        int colEnd = Math.min(bound(first.getLastColumn(), SpreadsheetVersion.EXCEL2007.getLastColumnIndex()),
            bound(second.getLastColumn(), SpreadsheetVersion.EXCEL2007.getLastColumnIndex()));
        return rowStart > rowEnd || colStart > colEnd ? null : new CellRangeAddress(rowStart, rowEnd, colStart, colEnd);
    }

    private static int bound(int value, int last) {
        return value < 0 ? last : value;
    }

    /** 解析范围一次，避免重复拆解同一规则。@author WangYunL */
    private static final class ScopedRule {
        private final WorkbookConditionalFormatReader.Rule rule;
        private final List<CellRangeAddress> ranges;

        ScopedRule(WorkbookConditionalFormatReader.Rule rule) {
            this.rule = rule;
            ranges = rule.scope.stream().map(CellRangeAddress::valueOf).collect(Collectors.toList());
        }
    }

    /** 单条记录表示一对规则的一个交集矩形。@author WangYunL */
    static final class Entry {
        public final String sheet;
        public final boolean locatable;
        public final String overlap;
        public final String anchor;
        public final int firstPosition;
        public final int secondPosition;
        public final String firstType;
        public final String secondType;
        public final boolean mayStop;

        Entry(String sheet, boolean visible, CellRangeAddress range, WorkbookConditionalFormatReader.Rule first,
              WorkbookConditionalFormatReader.Rule second) {
            this.sheet = sheet;
            locatable = visible;
            overlap = range.formatAsString();
            anchor = new CellReference(range.getFirstRow(), range.getFirstColumn()).formatAsString();
            firstPosition = first.position;
            secondPosition = second.position;
            firstType = WorkbookValidationInventory.excerpt(WorkbookConditionalFormatReader.typeLabel(first.type), MAX_TYPE_TEXT);
            secondType = WorkbookValidationInventory.excerpt(WorkbookConditionalFormatReader.typeLabel(second.type), MAX_TYPE_TEXT);
            boolean knownOrder = first.priority < second.priority && second.priority < Integer.MAX_VALUE;
            mayStop = first.stopIfTrue && knownOrder;
        }
    }

    /** 记录已完成的规则对比较及共享预算状态。@author WangYunL */
    public static final class Report {
        public final List<Entry> entries = new ArrayList<>();
        public int comparedPairs;
        public boolean truncated;
    }
}
