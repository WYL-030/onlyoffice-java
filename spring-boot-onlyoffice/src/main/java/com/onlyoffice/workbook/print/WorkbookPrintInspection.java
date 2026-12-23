package com.onlyoffice.workbook.print;

import com.onlyoffice.workbook.comparison.WorkbookComparison;

import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 返回每个工作表已保存的打印设置，分页结果另由文档服务生成。@author WangYunL */
public final class WorkbookPrintInspection {
    public final String revision;
    public final List<Sheet> sheets;

    private WorkbookPrintInspection(String revision, List<Sheet> sheets) {
        this.revision = revision;
        this.sheets = sheets;
    }

    public static WorkbookPrintInspection inspect(XSSFWorkbook book, String revision) {
        WorkbookComparison.checkWorkbook(book);
        List<Sheet> sheets = new ArrayList<>(book.getNumberOfSheets());
        for (int index = 0; index < book.getNumberOfSheets(); index++) {
            sheets.add(new Sheet(book, index));
        }
        return new WorkbookPrintInspection(revision, sheets);
    }

    /** 与现有比较共用设置读法，并补充单表的打印区域和重复标题。@author WangYunL */
    static final class Sheet {
        public final String name;
        public final String visibility;
        public final String printArea;
        public final String repeatingRows;
        public final String repeatingColumns;
        public final Map<String, String> settings;

        private Sheet(XSSFWorkbook book, int index) {
            XSSFSheet sheet = book.getSheetAt(index);
            name = sheet.getSheetName();
            visibility = book.getSheetVisibility(index).name();
            printArea = book.getPrintArea(index);
            repeatingRows = address(sheet.getRepeatingRows());
            repeatingColumns = address(sheet.getRepeatingColumns());
            settings = WorkbookPrintSettings.describe(sheet);
        }

        private static String address(CellRangeAddress value) {
            return value == null ? null : value.formatAsString();
        }
    }
}
