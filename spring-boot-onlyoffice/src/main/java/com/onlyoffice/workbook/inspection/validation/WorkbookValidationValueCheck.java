package com.onlyoffice.workbook.inspection.validation;

import com.onlyoffice.workbook.comparison.WorkbookComparison;
import com.onlyoffice.workbook.xml.WorkbookRuleXml;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.SheetVisibility;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** 仅扫描工作表实际保存的非空格，规则覆盖整列时也不会创建空单元格。@author WangYunL */
public final class WorkbookValidationValueCheck {
    private static final int MAX_PROBES = 2_000_000;
    private static final int MAX_RESULTS = 1000;
    private static final int MAX_VALUE = 180;
    private static final int MAX_RULE_TEXT = 360;
    private final Report report;
    private final WorkbookValidationListSources.Catalog catalog = new WorkbookValidationListSources.Catalog();
    private int remaining = MAX_PROBES;

    private WorkbookValidationValueCheck(boolean locatable) {
        report = new Report(locatable);
    }

    public static Report inspect(XSSFWorkbook book, String name) {
        WorkbookComparison.checkWorkbook(book);
        if (name.isEmpty()) {
            WorkbookValidationValueCheck check = new WorkbookValidationValueCheck(false);
            for (int index = 0; index < book.getNumberOfSheets(); index++) {
                check.scanSheet(book, index);
                if (check.report.truncated) {
                    break;
                }
            }
            return check.report;
        }
        int index = book.getSheetIndex(name);
        if (index < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择工作簿中存在的工作表");
        }
        WorkbookValidationValueCheck check = new WorkbookValidationValueCheck(book.getSheetVisibility(index) == SheetVisibility.VISIBLE);
        check.scanSheet(book, index);
        return check.report;
    }

    /** 统计每个来源表的实际检查范围，工作簿预算耗尽后保留已读取结果。@author WangYunL */
    private void scanSheet(XSSFWorkbook book, int index) {
        XSSFSheet sheet = book.getSheetAt(index);
        SheetVisibility visibility = book.getSheetVisibility(index);
        int oldChecked = report.checked;
        int oldSkippedRules = report.skippedRules;
        int oldSkippedValues = report.skippedValues;
        int oldFindings = report.entries.size();
        scan(sheet, visibility == SheetVisibility.VISIBLE);
        report.sheets.add(new SheetResult(sheet.getSheetName(), visibility.name(),
            report.checked - oldChecked, report.skippedRules - oldSkippedRules,
            report.skippedValues - oldSkippedValues, report.entries.size() - oldFindings, report.truncated));
    }

    private void scan(XSSFSheet sheet, boolean locatable) {
        Set<List<List<String>>> seen = new HashSet<>();
        WorkbookDataValidationReader rules = WorkbookDataValidationReader.read(sheet);
        WorkbookValidationListSources sources = new WorkbookValidationListSources(sheet, catalog);
        for (WorkbookDataValidationReader.Rule rule : rules.rules) {
            if (!seen.add(Arrays.asList(rule.scope, rule.fingerprint))) {
                continue;
            }
            WorkbookValidationValueRule test = rule.valueRule.apply(sources);
            if (test == null) {
                report.skippedRules++;
            } else if (!scanRule(sheet, rule, test, locatable)) {
                report.truncated = true;
                return;
            }
        }
    }

    private boolean scanRule(XSSFSheet sheet, WorkbookDataValidationReader.Rule rule, WorkbookValidationValueRule test, boolean locatable) {
        List<CellRangeAddress> ranges = rule.scope.stream().map(CellRangeAddress::valueOf).collect(Collectors.toList());
        for (Row row : sheet) {
            if (--remaining < 0) {
                return false;
            }
            for (Cell cell : row) {
                if (!checkCell(cell, rule, test, ranges, locatable)) {
                    return false;
                }
            }
        }
        return true;
    }

    private boolean checkCell(Cell cell, WorkbookDataValidationReader.Rule rule, WorkbookValidationValueRule test,
                              List<CellRangeAddress> ranges, boolean locatable) {
        if (--remaining < 0) {
            return false;
        }
        if (blank(cell)) {
            return true;
        }
        for (CellRangeAddress range : ranges) {
            if (--remaining < 0) {
                return false;
            }
            if (WorkbookRuleXml.contains(range, cell.getRowIndex(), cell.getColumnIndex())) {
                return evaluate(test, rule, cell, locatable);
            }
        }
        return true;
    }

    private static boolean blank(Cell cell) {
        CellType type = cell.getCellType();
        return type == CellType.BLANK || type == CellType.STRING && cell.getStringCellValue().isEmpty();
    }

    private boolean evaluate(WorkbookValidationValueRule test, WorkbookDataValidationReader.Rule rule, Cell cell, boolean locatable) {
        if (!test.supportsValue(cell)) {
            report.skippedValues++;
            return true;
        }
        report.checked++;
        String detail = test.problem(cell);
        if (detail.isEmpty()) {
            return true;
        }
        if (report.entries.size() == MAX_RESULTS) {
            return false;
        }
        report.entries.add(new Finding(cell, rule, detail, locatable));
        return true;
    }

    /** 清单中的值使用节选，工作簿中仍可定位实际内容。@author WangYunL */
    static final class Finding {
        public final String sheet;
        public final String address;
        public final String type;
        public final String value;
        public final String ruleSettings;
        public final String detail;
        public final boolean locatable;

        Finding(Cell cell, WorkbookDataValidationReader.Rule rule, String detail, boolean locatable) {
            this.sheet = cell.getSheet().getSheetName();
            this.address = cell.getAddress().formatAsString();
            this.type = rule.type;
            this.value = WorkbookValidationInventory.excerpt(cell.toString(), MAX_VALUE);
            this.ruleSettings = WorkbookValidationInventory.excerpt(rule.address + "\n" + String.join("\n", rule.settings), MAX_RULE_TEXT);
            this.detail = detail;
            this.locatable = locatable;
        }
    }

    /** 一格命中多条不同规则时分别给出结论，计数按规则和单元格组合。@author WangYunL */
    public static final class Report {
        public final List<Finding> entries = new ArrayList<>();
        public final List<SheetResult> sheets = new ArrayList<>();
        public final boolean locatable;
        public int checked;
        public int skippedRules;
        public int skippedValues;
        public boolean truncated;

        Report(boolean locatable) {
            this.locatable = locatable;
        }
    }

    /** 工作表汇总也包括无问题和部分检查的工作表。@author WangYunL */
    static final class SheetResult {
        public final String name;
        public final String visibility;
        public final int checked;
        public final int skippedRules;
        public final int skippedValues;
        public final int findings;
        public final boolean partial;

        SheetResult(String name, String visibility, int checked, int skippedRules, int skippedValues, int findings, boolean partial) {
            this.name = name;
            this.visibility = visibility;
            this.checked = checked;
            this.skippedRules = skippedRules;
            this.skippedValues = skippedValues;
            this.findings = findings;
            this.partial = partial;
        }
    }
}
