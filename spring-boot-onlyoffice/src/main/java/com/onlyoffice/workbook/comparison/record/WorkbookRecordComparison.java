package com.onlyoffice.workbook.comparison.record;

import com.onlyoffice.workbook.comparison.WorkbookCellAppearance;
import com.onlyoffice.workbook.comparison.WorkbookCellProtection;
import com.onlyoffice.workbook.comparison.WorkbookComparison;
import com.onlyoffice.workbook.comparison.WorkbookComparisonCell;
import com.onlyoffice.workbook.comparison.WorkbookComparisonResult;
import com.onlyoffice.workbook.comparison.WorkbookExternalLinkComparison;
import com.onlyoffice.workbook.comparison.WorkbookProtectionSettings;

import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.util.CellAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;

/** 按唯一编号配对行、按同名表头配对值，保留双侧坐标及独有行的完整内容。@author WangYunL */
public final class WorkbookRecordComparison {
    private final WorkbookComparisonResult result;
    private final DataFormatter formatter = recordFormatter();
    private final WorkbookCellAppearance appearance = new WorkbookCellAppearance();
    private final WorkbookExternalRecordLinks externalLinks;
    private final WorkbookRecordOptions options;

    private WorkbookRecordComparison(String originalName, String revisedName, WorkbookRecordOptions options, WorkbookExternalRecordLinks externalLinks) {
        result = new WorkbookComparisonResult(originalName, revisedName);
        result.recordSummary = new WorkbookComparisonResult.RecordSummary(options.keys);
        this.options = options;
        this.externalLinks = externalLinks;
    }

    public static Map<String, Object> fields(XSSFWorkbook before, XSSFWorkbook after, WorkbookRecordOptions options) {
        WorkbookComparison.checkWorkbook(before);
        WorkbookComparison.checkWorkbook(after);
        Map<String, Object> output = new LinkedHashMap<>(2);
        output.put("original", WorkbookRecordTable.inspect(before, options.original, "原表"));
        output.put("revised", WorkbookRecordTable.inspect(after, options.revised, "新版"));
        return output;
    }

    /** 两侧各自预检，复用正式比较的文件预算与公式缓存设置。@author WangYunL */
    public static Map<String, Object> check(XSSFWorkbook before, XSSFWorkbook after, WorkbookRecordOptions options,
                                     WorkbookRecordCheckCsv csv) {
        WorkbookComparison.checkWorkbook(before);
        WorkbookComparison.checkWorkbook(after);
        DataFormatter formatter = recordFormatter();
        WorkbookRecordCheck original = new WorkbookRecordCheck(options.original.sheet,
            csv == null ? null : csv.side(true, options.original.sheet));
        WorkbookRecordCheck revised = new WorkbookRecordCheck(options.revised.sheet,
            csv == null ? null : csv.side(false, options.revised.sheet));
        WorkbookRecordTable left = WorkbookRecordTable.check(before, options.original, "原表", options, formatter, original);
        WorkbookRecordTable right = WorkbookRecordTable.check(after, options.revised, "新版", options, formatter, revised);
        Map<String, Object> results = new LinkedHashMap<>(4);
        results.put("original", original);
        results.put("revised", revised);
        if (left != null && right != null) {
            requireCompareFields(left, right, options);
            if (csv == null && original.issueCount == 0 && revised.issueCount == 0) {
                results.put("overview", new WorkbookRecordMatchOverview(left, right, options.keys.get(0)));
            }
        }
        return results;
    }

    private static DataFormatter recordFormatter() {
        DataFormatter formatter = new DataFormatter(Locale.SIMPLIFIED_CHINESE);
        formatter.setUseCachedValuesForFormulaCells(true);
        return formatter;
    }

    public static WorkbookComparisonResult compare(String originalName, String revisedName, XSSFWorkbook before, XSSFWorkbook after,
                                          WorkbookRecordOptions options) throws IOException {
        WorkbookComparison.checkWorkbook(before);
        WorkbookComparison.checkWorkbook(after);
        WorkbookRecordComparison comparison = new WorkbookRecordComparison(originalName, revisedName, options,
            new WorkbookExternalRecordLinks(before, after));
        WorkbookRecordTable left = WorkbookRecordTable.read(before, options.original, "原表", options, comparison.formatter);
        WorkbookRecordTable right = WorkbookRecordTable.read(after, options.revised, "新版", options, comparison.formatter);
        requireCompareFields(left, right, options);
        comparison.result.recordSummary.ignoreKeyCase = options.ignoreKeyCase;
        comparison.result.recordSummary.matchNumericText = options.matchNumericText;
        comparison.result.recordSummary.compareFields = options.compareFields;
        WorkbookComparisonResult.SheetPair pair = comparison.result.sheet(left.sheet.getSheetName(), right.sheet.getSheetName());
        comparison.compareHeaders(pair, left, right);
        // 批注和超链接按已配对的记录字段比较，与单元格值分别判断。@author WangYunL
        comparison.compareRows(pair, left, right);
        return comparison.result;
    }

    private static void requireCompareFields(WorkbookRecordTable left, WorkbookRecordTable right, WorkbookRecordOptions options) {
        if (options.compareFields.stream().anyMatch(field -> !left.columns.containsKey(field) && !right.columns.containsKey(field))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "比较字段不在当前两侧表头中，请重新选择");
        }
    }

    private void compareHeaders(WorkbookComparisonResult.SheetPair pair, WorkbookRecordTable left, WorkbookRecordTable right) {
        Set<String> all = new LinkedHashSet<>(left.columns.keySet());
        all.addAll(right.columns.keySet());
        for (String field : all) {
            if (!options.includesField(field)) {
                continue;
            }
            String before = address(left.headerRow, left.columns.get(field));
            String after = address(right.headerRow, right.columns.get(field));
            if (before == null || after == null) {
                WorkbookComparisonResult.RecordLocation location = new WorkbookComparisonResult.RecordLocation(null, field, before, after);
                result.addRecord(pair, "structure", before == null ? "新增字段" : "删除字段",
                    WorkbookComparisonCell.structure(before == null ? null : field),
                    WorkbookComparisonCell.structure(after == null ? null : field), location);
            }
        }
    }

    private void compareRows(WorkbookComparisonResult.SheetPair pair, WorkbookRecordTable left, WorkbookRecordTable right)
        throws IOException {
        WorkbookCommentComparison.RecordComments comments = new WorkbookCommentComparison.RecordComments(left, right, options);
        WorkbookRecordLinks links = new WorkbookRecordLinks(left, right, options);
        Set<List<String>> keys = new LinkedHashSet<>(left.entries.keySet());
        keys.addAll(right.entries.keySet());
        for (List<String> key : keys) {
            WorkbookRecordTable.Entry before = left.entries.get(key);
            WorkbookRecordTable.Entry after = right.entries.get(key);
            if (before == null || after == null) {
                wholeRow(pair, left, right, before, after);
                comments.compare(result, pair, before, after);
                links.compare(result, pair, before, after);
            } else {
                result.recordSummary.matched++;
                int beginning = pair.count;
                compareFields(pair, left, right, before, after);
                comments.compare(result, pair, before, after);
                links.compare(result, pair, before, after);
                if (pair.count > beginning) {
                    result.recordSummary.changed++;
                }
            }
        }
    }

    private void compareFields(WorkbookComparisonResult.SheetPair pair, WorkbookRecordTable left, WorkbookRecordTable right,
                               WorkbookRecordTable.Entry before, WorkbookRecordTable.Entry after) {
        Set<String> fields = new LinkedHashSet<>(before.cells.keySet());
        fields.addAll(after.cells.keySet());
        left.addPhysicalFields(before.row, fields);
        right.addPhysicalFields(after.row, fields);
        for (String field : fields) {
            if (!options.includesField(field)) {
                continue;
            }
            WorkbookComparisonCell oldCell = WorkbookComparisonCell.read(before.cells.get(field), formatter);
            WorkbookComparisonCell newCell = WorkbookComparisonCell.read(after.cells.get(field), formatter);
            String kind = WorkbookComparisonCell.difference(oldCell, newCell);
            Integer oldColumn = left.columns.get(field);
            Integer newColumn = right.columns.get(field);
            WorkbookCellAppearance.Difference style = oldColumn == null || newColumn == null ? null
                : appearance.compare(left.sheet, before.row - 1, oldColumn, right.sheet, after.row - 1, newColumn);
            // 按实际记录位置读取锁定与隐藏公式标记，字段换列不产生误报。@author WangYunL
            WorkbookCellProtection oldProtection = WorkbookCellProtection.read(left.sheet, before.row - 1, oldColumn);
            WorkbookCellProtection newProtection = WorkbookCellProtection.read(right.sheet, after.row - 1, newColumn);
            boolean protectionChanged = oldProtection != null && newProtection != null && oldProtection != newProtection;
            // 公式字面值相同时，仍可能因工作簿外链换源而改变同一字段的依赖。@author WangYunL
            WorkbookExternalRecordLinks.Difference external = externalLinks.difference(oldCell, newCell);
            boolean unchanged = kind == null && style == null && !protectionChanged && external == null;
            if (unchanged) {
                continue;
            }
            WorkbookComparisonResult.RecordLocation location = new WorkbookComparisonResult.RecordLocation(before.key, field,
                address(before.row, oldColumn), address(after.row, newColumn));
            if (kind != null) {
                result.addRecord(pair, kind, null, oldCell, newCell, location);
            }
            if (style != null) {
                result.addRecord(pair, WorkbookCellAppearance.KIND, style.label, style.before, style.after, location);
            }
            if (protectionChanged) {
                result.addRecord(pair, WorkbookProtectionSettings.KIND, "单元格保护",
                    oldProtection.describe(), newProtection.describe(), location);
            }
            if (external != null) {
                result.addRecord(pair, WorkbookExternalLinkComparison.KIND, "字段外部来源变更", external.before, external.after, location);
            }
        }
    }

    private void wholeRow(WorkbookComparisonResult.SheetPair pair, WorkbookRecordTable left, WorkbookRecordTable right,
                          WorkbookRecordTable.Entry before, WorkbookRecordTable.Entry after) {
        if (before == null) {
            result.recordSummary.added++;
            WorkbookComparisonResult.RecordLocation location = WorkbookComparisonResult.RecordLocation.wholeRow(after.key, after.row, false, right.selectedMarkColumns);
            result.addRecord(pair, "record-added", null, null, rowValue(after), location);
        } else {
            result.recordSummary.removed++;
            WorkbookComparisonResult.RecordLocation location = WorkbookComparisonResult.RecordLocation.wholeRow(before.key, before.row, true, left.selectedMarkColumns);
            result.addRecord(pair, "record-removed", null, rowValue(before), null, location);
        }
    }

    private WorkbookComparisonCell rowValue(WorkbookRecordTable.Entry entry) {
        StringJoiner details = new StringJoiner("\n");
        entry.cells.forEach((field, cell) -> {
            if (!options.includesField(field) && !options.keys.contains(field)) {
                return;
            }
            WorkbookComparisonCell value = WorkbookComparisonCell.read(cell, formatter);
            if (value != null) {
                String stored = value.display == null ? value.value : value.display;
                if (stored == null) {
                    stored = "未保存结果";
                }
                details.add(field + "  " + (value.formula == null ? stored : value.formula + " · " + stored));
            }
        });
        return WorkbookComparisonCell.structure(details.toString());
    }

    private static String address(int row, Integer column) {
        return column == null ? null : new CellAddress(row - 1, column).formatAsString();
    }
}
