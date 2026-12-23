package com.onlyoffice.workbook.comparison;

import com.onlyoffice.workbook.xml.WorkbookRuleXml;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.DefaultIndexedColorMap;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFColor;
import org.apache.poi.xssf.usermodel.XSSFRow;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 只修改副本的差异位置，兼容单元格、整条记录和工作表级变化。@author WangYunL */
final class WorkbookChangeMarks {
    private static final byte[] ORIGINAL = {(byte) 255, (byte) 221, (byte) 223};
    private static final byte[] REVISED = {(byte) 219, (byte) 243, (byte) 225};
    private static final int MAX_STYLES = 64000;
    private static final int INITIAL_CAPACITY = 32;
    private final XSSFColor fill;
    private final Map<Short, XSSFCellStyle> styles = new HashMap<>(INITIAL_CAPACITY);
    private final Set<Cell> marked = new HashSet<>(INITIAL_CAPACITY);
    private final Set<XSSFSheet> tabs = new HashSet<>(INITIAL_CAPACITY);

    private WorkbookChangeMarks(boolean original) {
        fill = new XSSFColor(original ? ORIGINAL : REVISED, new DefaultIndexedColorMap());
    }

    static boolean apply(XSSFWorkbook workbook, List<WorkbookComparisonResult.SheetPair> sheets,
                         List<WorkbookComparisonResult.Change> changes, boolean original) {
        WorkbookChangeMarks marks = new WorkbookChangeMarks(original);
        for (WorkbookComparisonResult.Change change : changes) {
            if ((original ? change.before : change.after) != null) {
                marks.markChange(workbook, sheets.get(change.sheetId), change, original);
            }
        }
        return !marks.marked.isEmpty() || !marks.tabs.isEmpty();
    }

    /** 具有实际目标的范围标记各自的工作表标签，并保留内部表格定义。@author WangYunL */
    private void markChange(XSSFWorkbook workbook, WorkbookComparisonResult.SheetPair pair, WorkbookComparisonResult.Change change,
                            boolean original) {
        if (change.range != null && change.range.hasOwnSheets()) {
            String sheetName = original ? change.range.originalSheet : change.range.revisedSheet;
            if (sheetName != null) {
                XSSFSheet sheet = workbook.getSheet(sheetName);
                String address = original ? change.range.originalAddress : change.range.revisedAddress;
                if (WorkbookExternalLinkComparison.KIND.equals(change.kind) && address != null) {
                    // 外部来源关联首个引用公式，标记该单元格并保存原有外链结构。@author WangYunL
                    markAddress(sheet, address);
                } else {
                    markTab(sheet);
                }
            }
            return;
        }
        // 工作簿级保护没有单元格，仅写入清单且保持保护定义原样。@author WangYunL
        if (pair.workbookScope) {
            return;
        }
        XSSFSheet sheet = workbook.getSheet(original ? pair.originalName : pair.revisedName);
        mark(sheet, change, original);
    }

    private void markTab(XSSFSheet sheet) {
        if (tabs.add(sheet)) {
            sheet.setTabColor(fill);
        }
    }

    private void mark(XSSFSheet sheet, WorkbookComparisonResult.Change change, boolean original) {
        WorkbookComparisonResult.RecordLocation record = change.record;
        if (record == null) {
            // 布局差异标注工作表标签，保留整组行列及窗格原样。@author WangYunL
            if (change.range != null && usesRangeStart(change.kind)) {
                // 链接及保护区域各自标记范围起点，避免批量修改内部单元格。@author WangYunL
                String scope = original ? change.range.originalAddress : change.range.revisedAddress;
                String firstRange = scope.split(" ", 2)[0];
                markAddress(sheet, WorkbookRuleXml.firstCell(firstRange));
            } else if (change.address == null || WorkbookSheetLayout.KIND.equals(change.kind)) {
                markTab(sheet);
            } else {
                int separator = change.address.indexOf(':');
                String address = separator < 0 ? change.address : change.address.substring(0, separator);
                markAddress(sheet, address);
            }
            return;
        }
        int wholeRow = original ? record.originalRow : record.revisedRow;
        if (wholeRow > 0) {
            for (Cell cell : sheet.getRow(wholeRow - 1)) {
                boolean selected = record.markedColumns == null || record.markedColumns.contains(cell.getColumnIndex());
                if (selected && cell.getCellType() != CellType.BLANK) {
                    paint(cell);
                }
            }
        } else {
            markAddress(sheet, original ? record.originalAddress : record.revisedAddress);
        }
    }

    private static boolean usesRangeStart(String kind) {
        return WorkbookHyperlinkComparison.KIND.equals(kind) || WorkbookProtectionSettings.KIND.equals(kind);
    }

    private void markAddress(XSSFSheet sheet, String address) {
        CellReference location = new CellReference(address);
        Row row = sheet.getRow(location.getRow());
        if (row == null) {
            row = sheet.createRow(location.getRow());
        }
        int column = location.getCol();
        Cell cell = row.getCell(column);
        paint(cell == null ? row.createCell(column, CellType.BLANK) : cell);
    }

    /** 同一原样式只复制一次，颜色标记保留字体、数字格式、边框和对齐。@author WangYunL */
    private void paint(Cell cell) {
        if (marked.add(cell)) {
            XSSFSheet sheet = (XSSFSheet) cell.getSheet();
            XSSFCellStyle base = WorkbookCellAppearance.effective(sheet, (XSSFRow) cell.getRow(), (XSSFCell) cell, cell.getColumnIndex());
            cell.setCellStyle(styles.computeIfAbsent(base.getIndex(), key -> highlighted(sheet.getWorkbook(), base)));
        }
    }

    private XSSFCellStyle highlighted(XSSFWorkbook workbook, XSSFCellStyle base) {
        if (workbook.getNumCellStyles() >= MAX_STYLES) {
            throw WorkbookComparisonResult.tooLarge("工作簿样式达到上限，无法为副本添加差异颜色");
        }
        XSSFCellStyle style = workbook.createCellStyle();
        style.cloneStyleFrom(base);
        style.setFillForegroundColor(fill);
        style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        return style;
    }
}
