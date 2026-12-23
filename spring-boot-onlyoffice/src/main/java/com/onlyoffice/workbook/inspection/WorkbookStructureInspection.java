package com.onlyoffice.workbook.inspection;

import com.onlyoffice.workbook.comparison.WorkbookComparison;
import com.onlyoffice.workbook.comparison.WorkbookSheetLayout;
import com.onlyoffice.workbook.copy.WorkbookTabColorCopy;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.XSSFChartSheet;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.util.ArrayList;
import java.util.List;

/** 汇总实际保存的工作表状态、数据范围和隐藏区段。@author WangYunL */
final class WorkbookStructureInspection {
    private WorkbookStructureInspection() {
    }

    static List<Sheet> inspect(XSSFWorkbook book) {
        WorkbookComparison.checkWorkbook(book);
        List<Sheet> result = new ArrayList<>(book.getNumberOfSheets());
        for (int index = 0; index < book.getNumberOfSheets(); index++) {
            result.add(new Sheet(book.getSheetAt(index), book.getSheetVisibility(index).name()));
        }
        return result;
    }

    /** 导出的默认范围使用与界面相同的数据定义。@author WangYunL */
    static String dataRange(XSSFSheet sheet) {
        return new CellSummary(sheet).range();
    }

    /** 每张表只交付结构信息，单元格正文仍在原表读取。@author WangYunL */
    static final class Sheet {
        public final String name;
        public final String visibility;
        public final String range;
        public final int populated;
        public final int formulas;
        public final int mergedRegions;
        public final String pane;
        /** 图表页可以检查，但没有可冻结的行列。@author WangYunL */
        public final boolean worksheet;
        public final WorkbookTabColorCopy.TabColor tabColor;
        public final WorkbookSheetLayout.HiddenRanges hiddenRows;
        public final WorkbookSheetLayout.HiddenRanges hiddenColumns;

        Sheet(XSSFSheet sheet, String visibility) {
            this.visibility = visibility;
            name = sheet.getSheetName();
            CellSummary cells = new CellSummary(sheet);
            populated = cells.populated;
            formulas = cells.formulas;
            range = cells.range();
            mergedRegions = sheet.getNumMergedRegions();
            pane = WorkbookSheetLayout.pane(sheet);
            worksheet = !(sheet instanceof XSSFChartSheet);
            tabColor = WorkbookTabColorCopy.inspect(sheet);
            hiddenRows = WorkbookSheetLayout.hiddenRows(sheet);
            hiddenColumns = WorkbookSheetLayout.hiddenColumns(sheet);
        }
    }

    /** 仅计带值或公式的单元格，排除用于版式的空单元格。@author WangYunL */
    private static final class CellSummary {
        private int firstRow = Integer.MAX_VALUE;
        private int firstColumn = Integer.MAX_VALUE;
        private int lastRow;
        private int lastColumn;
        private int populated;
        private int formulas;

        CellSummary(XSSFSheet sheet) {
            for (Row row : sheet) {
                for (Cell cell : row) {
                    if (cell.getCellType() != CellType.BLANK) {
                        record(cell);
                    }
                }
            }
        }

        private void record(Cell cell) {
            populated++;
            if (cell.getCellType() == CellType.FORMULA) {
                formulas++;
            }
            firstRow = Math.min(firstRow, cell.getRowIndex());
            firstColumn = Math.min(firstColumn, cell.getColumnIndex());
            lastRow = Math.max(lastRow, cell.getRowIndex());
            lastColumn = Math.max(lastColumn, cell.getColumnIndex());
        }

        private String range() {
            if (populated == 0) {
                return "";
            }
            String first = new CellReference(firstRow, firstColumn).formatAsString();
            String last = new CellReference(lastRow, lastColumn).formatAsString();
            return first.equals(last) ? first : first + ":" + last;
        }
    }
}
