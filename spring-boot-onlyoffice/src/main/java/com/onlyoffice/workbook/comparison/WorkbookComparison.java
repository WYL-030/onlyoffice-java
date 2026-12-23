package com.onlyoffice.workbook.comparison;

import com.onlyoffice.workbook.comparison.chart.WorkbookChartComparison;
import com.onlyoffice.workbook.comparison.chart.WorkbookPivotComparison;
import com.onlyoffice.workbook.comparison.record.WorkbookCommentComparison;
import com.onlyoffice.workbook.inspection.validation.WorkbookConditionalFormatComparison;
import com.onlyoffice.workbook.inspection.validation.WorkbookDataValidationComparison;
import com.onlyoffice.workbook.print.WorkbookPrintSettings;

import org.apache.poi.ss.SpreadsheetVersion;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.SheetVisibility;
import org.apache.poi.ss.util.CellAddress;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.IOException;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/** 按同名工作表和单元格坐标比较，只遍历实际出现的单元格。@author WangYunL */
public final class WorkbookComparison {
    private static final int MAX_SHEETS = 80;
    private static final int MAX_CELLS = 60000;
    private static final int INITIAL_SPARSE_CAPACITY = 64;
    private static final int MAX_COLUMNS = SpreadsheetVersion.EXCEL2007.getMaxColumns();
    private final DataFormatter formatter = new DataFormatter(Locale.SIMPLIFIED_CHINESE);
    private final WorkbookCellAppearance appearance = new WorkbookCellAppearance();
    private final WorkbookComparisonResult result;

    private WorkbookComparison(String originalName, String revisedName) {
        result = new WorkbookComparisonResult(originalName, revisedName);
        formatter.setUseCachedValuesForFormulaCells(true);
    }

    static WorkbookComparisonResult compare(String originalName, String revisedName, XSSFWorkbook original, XSSFWorkbook revised,
                                            WorkbookSheetPairing pairing) throws IOException {
        WorkbookComparison comparison = new WorkbookComparison(originalName, revisedName);
        comparison.result.selectedSheetsOnly = pairing.selectedOnly();
        comparison.compareSheets(pairing.plan(index(original), index(revised)));
        // 格式化表格可以在不同工作表间移动，从整份工作簿匹配定义。@author WangYunL
        WorkbookStructuredTableComparison.compare(comparison.result, original, revised);
        // 浮动图表也可以跨工作表移动，保留各自的绘图锚点。@author WangYunL
        WorkbookChartComparison.compare(comparison.result, original, revised);
        // 透视表可跨表移动，配置差异使用各自的真实显示范围。@author WangYunL
        WorkbookPivotComparison.compare(comparison.result, original, revised);
        // 单元格批注和数值独立保存，包含只有备注的空白位置。@author WangYunL
        WorkbookCommentComparison.compare(comparison.result, original, revised);
        // 名称可能指向其它工作表，工作表对建立后再对照全局和局部定义。@author WangYunL
        WorkbookDefinedNameComparison.compare(comparison.result, original, revised);
        // 工作簿级的结构、窗口和修订锁定与工作表配置分别核对。@author WangYunL
        if (!pairing.selectedOnly()) {
            WorkbookProtectionSettings.compareWorkbook(comparison.result, original, revised);
            // Excel 外链编号可能原样保留，单独读取链接表以核对实际来源。@author WangYunL
            WorkbookExternalLinkComparison.compare(comparison.result, original, revised);
            // 计算设置独立于单元格公式及其保存结果，按工作簿级别展示。@author WangYunL
            WorkbookCalculationComparison.compare(comparison.result, original, revised);
        }
        return comparison.result;
    }

    private static Map<String, XSSFSheet> index(XSSFWorkbook book) {
        checkWorkbook(book);
        Map<String, XSSFSheet> sheets = new LinkedHashMap<>();
        for (int index = 0; index < book.getNumberOfSheets(); index++) {
            XSSFSheet sheet = book.getSheetAt(index);
            if (sheets.put(sheet.getSheetName().toLowerCase(Locale.ROOT), sheet) != null) {
                throw new IllegalArgumentException("工作表名称重复");
            }
        }
        return sheets;
    }

    /** 两种方式使用相同的工作簿负载限制。@author WangYunL */
    public static void checkWorkbook(XSSFWorkbook book) {
        if (book.getNumberOfSheets() > MAX_SHEETS) {
            throw WorkbookComparisonResult.tooLarge("单份工作簿最多比较 80 张工作表");
        }
        int cells = 0;
        for (int index = 0; index < book.getNumberOfSheets(); index++) {
            XSSFSheet sheet = book.getSheetAt(index);
            for (Row row : sheet) {
                cells += row.getPhysicalNumberOfCells();
                if (cells > MAX_CELLS) {
                    throw WorkbookComparisonResult.tooLarge("单份工作簿最多比较 60000 个实际单元格");
                }
            }
        }
    }

    private void compareSheets(List<WorkbookSheetPairing.Entry> entries) {
        for (WorkbookSheetPairing.Entry entry : entries) {
            XSSFSheet left = entry.original;
            XSSFSheet right = entry.revised;
            WorkbookComparisonResult.SheetPair pair = result.sheet(sheetName(left), sheetName(right));
            if (left == null || right == null) {
                structure(pair, null, left == null ? "新增工作表" : "删除工作表", pair.originalName, pair.revisedName);
            } else {
                compareSheetInfo(pair, left, right, entry.oldPosition, entry.newPosition);
            }
            compareCells(pair, left, right);
            // 保留实际链接范围，包含只有链接声明的空单元格。@author WangYunL
            WorkbookHyperlinkComparison.compare(result, pair, left, right);
            // 保存的保护规则可以覆盖空白区域，按工作表单独读取。@author WangYunL
            WorkbookProtectionSettings.compareSheet(result, pair, left, right);
            WorkbookProtectedRanges.compare(result, pair, left, right);
        }
    }

    private static String sheetName(XSSFSheet sheet) {
        return sheet == null ? null : sheet.getSheetName();
    }

    private void compareSheetInfo(WorkbookComparisonResult.SheetPair pair, XSSFSheet left, XSSFSheet right,
                                  int oldPosition, int newPosition) {
        if (!pair.originalName.equals(pair.revisedName)) {
            structure(pair, null, "工作表名称", pair.originalName, pair.revisedName);
        }
        if (oldPosition != newPosition) {
            structure(pair, null, "共有工作表顺序", Integer.toString(oldPosition + 1), Integer.toString(newPosition + 1));
        }
        String oldVisibility = visibility(left);
        String newVisibility = visibility(right);
        if (!oldVisibility.equals(newVisibility)) {
            structure(pair, null, "工作表可见性", oldVisibility, newVisibility);
        }
        Set<String> oldMerges = merges(left);
        Set<String> newMerges = merges(right);
        for (String range : oldMerges) {
            if (!newMerges.contains(range)) {
                structure(pair, range, "取消合并", range, null);
            }
        }
        for (String range : newMerges) {
            if (!oldMerges.contains(range)) {
                structure(pair, range, "新增合并", null, range);
            }
        }
        // 布局按照物理位置比较，单元格和值的比较仍独立处理。@author WangYunL
        WorkbookSheetLayout.compare(result, pair, left, right);
        // 保存的筛选与排序独立于当前行是否隐藏。@author WangYunL
        WorkbookSheetFilterComparison.compare(result, pair, left, right);
        // 打印差异读取工作表保存的设置，不依赖在线查看器的临时选项。@author WangYunL
        WorkbookPrintSettings.compare(result, pair, left, right);
        // 数据验证属于工作表设置，连同空白应用范围一起比较。@author WangYunL
        WorkbookDataValidationComparison.compare(result, pair, left, right);
        // 条件格式按规则和相对执行顺序核对，显示时由原始工作簿处理。@author WangYunL
        WorkbookConditionalFormatComparison.compare(result, pair, left, right);
    }

    private static String visibility(XSSFSheet sheet) {
        XSSFWorkbook book = sheet.getWorkbook();
        SheetVisibility status = book.getSheetVisibility(book.getSheetIndex(sheet));
        switch (status) {
            case HIDDEN: return "隐藏";
            case VERY_HIDDEN: return "深度隐藏";
            default: return "可见";
        }
    }

    private static Set<String> merges(XSSFSheet sheet) {
        return sheet.getMergedRegions().stream().map(CellRangeAddress::formatAsString)
            .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private void structure(WorkbookComparisonResult.SheetPair pair, String address, String label, String before, String after) {
        result.add(pair, "structure", address, label, WorkbookComparisonCell.structure(before), WorkbookComparisonCell.structure(after));
    }

    private static Map<Long, XSSFCell> cells(XSSFSheet sheet) {
        if (sheet == null) {
            return Collections.emptyMap();
        }
        Map<Long, XSSFCell> positions = new HashMap<>(INITIAL_SPARSE_CAPACITY);
        for (Row row : sheet) {
            for (Cell cell : row) {
                // 显式空格也可能有格式，值读取仍将其视为空白。@author WangYunL
                long position = (long) cell.getRowIndex() * MAX_COLUMNS + cell.getColumnIndex();
                positions.put(position, (XSSFCell) cell);
            }
        }
        return positions;
    }

    private void compareCells(WorkbookComparisonResult.SheetPair pair, XSSFSheet original, XSSFSheet revised) {
        Map<Long, XSSFCell> left = cells(original);
        Map<Long, XSSFCell> right = cells(revised);
        Set<Long> positions = new TreeSet<>(left.keySet());
        positions.addAll(right.keySet());
        for (long position : positions) {
            WorkbookComparisonCell before = WorkbookComparisonCell.read(left.get(position), formatter);
            WorkbookComparisonCell after = WorkbookComparisonCell.read(right.get(position), formatter);
            String kind = WorkbookComparisonCell.difference(before, after);
            int row = (int) (position / MAX_COLUMNS);
            int column = (int) (position % MAX_COLUMNS);
            WorkbookCellAppearance.Difference style = original == null || revised == null ? null
                : appearance.compare(original, row, column, revised, row, column);
            WorkbookCellProtection oldProtection = WorkbookCellProtection.read(original, row, column);
            WorkbookCellProtection newProtection = WorkbookCellProtection.read(revised, row, column);
            boolean protectionChanged = oldProtection != null && newProtection != null && oldProtection != newProtection;
            if (kind == null && style == null && !protectionChanged) {
                continue;
            }
            String address = new CellAddress(row, column).formatAsString();
            if (kind != null) {
                result.add(pair, kind, address, null, before, after);
            }
            if (style != null) {
                result.add(pair, WorkbookCellAppearance.KIND, address, style.label, style.before, style.after);
            }
            if (protectionChanged) {
                result.add(pair, WorkbookProtectionSettings.KIND, address, "单元格保护", oldProtection.describe(), newProtection.describe());
            }
        }
    }
}
