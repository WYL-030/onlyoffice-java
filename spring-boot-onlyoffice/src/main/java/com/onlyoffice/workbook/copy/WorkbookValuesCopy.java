package com.onlyoffice.workbook.copy;

import com.onlyoffice.workbook.comparison.WorkbookComparison;
import com.onlyoffice.workbook.comparison.WorkbookComparisonSource;
import com.onlyoffice.workbook.inspection.WorkbookFormulaInspection;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFRichTextString;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFTable;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTCalcChain;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTCell;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTTableColumn;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.STCellType;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** 使用工作簿实际保存的公式结果生成独立副本，保留单元格类型及样式。@author WangYunL */
public final class WorkbookValuesCopy {
    private static final int MAX_EXAMPLES = 12;

    private WorkbookValuesCopy() {
    }

    public static Report inspect(XSSFWorkbook workbook, String revision) {
        WorkbookComparison.checkWorkbook(workbook);
        Report report = new Report(revision);
        for (int index = 0; index < workbook.getNumberOfSheets(); index++) {
            XSSFSheet sheet = workbook.getSheetAt(index);
            SheetSummary summary = new SheetSummary(sheet.getSheetName());
            for (Row row : sheet) {
                for (Cell cell : row) {
                    CTCell stored = ((XSSFCell) cell).getCTCell();
                    if (stored.isSetF()) {
                        summary.formulas++;
                        if (!usable(stored, workbook)) {
                            summary.unavailable++;
                            if (summary.examples.size() < MAX_EXAMPLES) {
                                summary.examples.add(cell.getAddress().formatAsString());
                            }
                        } else if (STCellType.E.equals(stored.getT())) {
                            summary.errors++;
                        }
                    }
                }
            }
            report.append(summary);
        }
        return report;
    }

    private static boolean usable(CTCell cell, XSSFWorkbook workbook) {
        String raw = Objects.toString(cell.getV(), "");
        if (WorkbookFormulaInspection.withoutResult(cell, raw)) {
            return false;
        }
        STCellType.Enum type = cell.getT();
        try {
            if (type == null || STCellType.N.equals(type)) {
                return Double.isFinite(Double.parseDouble(raw));
            }
            if (STCellType.S.equals(type)) {
                int index = Integer.parseInt(raw);
                return index >= 0 && index < workbook.getSharedStringSource().getUniqueCount();
            }
            if (STCellType.B.equals(type)) {
                return "0".equals(raw) || "1".equals(raw);
            }
            return STCellType.STR.equals(type) || STCellType.E.equals(type);
        } catch (NumberFormatException malformed) {
            return false;
        }
    }

    public static String write(WorkbookComparisonSource source, Path output) throws IOException {
        XSSFWorkbook workbook = source.workbook;
        Report report = inspect(workbook, "");
        if (report.formulas == 0) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "此工作簿没有需要转为数值的公式");
        }
        if (report.unavailable > 0) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "有 " + report.unavailable + " 处公式没有可用的保存结果，请在 Excel 中重算并保存后再试");
        }
        for (int index = 0; index < workbook.getNumberOfSheets(); index++) {
            convert(workbook.getSheetAt(index));
        }
        if (workbook.getCalculationChain() != null) {
            CTCalcChain chain = workbook.getCalculationChain().getCTCalcChain();
            chain.getCList().clear();
        }
        try (OutputStream stream = Files.newOutputStream(output)) {
            workbook.write(stream);
        }
        return source.name.substring(0, source.name.lastIndexOf('.')) + "-数值副本.xlsx";
    }

    /** 直接移除公式节点，避免数组公式删除接口清空其余成员的保存值。@author WangYunL */
    private static void convert(XSSFSheet sheet) {
        for (Row row : sheet) {
            for (Cell cell : row) {
                CTCell stored = ((XSSFCell) cell).getCTCell();
                if (stored.isSetF()) {
                    stored.unsetF();
                    if (stored.isSetCm()) {
                        stored.unsetCm();
                    }
                    if (STCellType.STR.equals(stored.getT())) {
                        stored.setIs(new XSSFRichTextString(stored.getV()).getCTRst());
                        stored.unsetV();
                        stored.setT(STCellType.INLINE_STR);
                    }
                }
            }
        }
        for (XSSFTable table : sheet.getTables()) {
            clearTableFormulas(table);
        }
    }

    /** 去掉表格列中会重新填充单元格公式的计算配置。@author WangYunL */
    private static void clearTableFormulas(XSSFTable table) {
        if (table.getCTTable().getTableColumns() == null) {
            return;
        }
        for (CTTableColumn column : table.getCTTable().getTableColumns().getTableColumnList()) {
            if (column.isSetCalculatedColumnFormula()) {
                column.unsetCalculatedColumnFormula();
            }
            if (column.isSetTotalsRowFormula()) {
                column.unsetTotalsRowFormula();
            }
            if (column.isSetTotalsRowFunction()) {
                column.unsetTotalsRowFunction();
            }
        }
    }

    /** 全篇公式结果清单及其已保存版本。@author WangYunL */
    public static final class Report {
        public final String revision;
        public final List<SheetSummary> sheets = new ArrayList<>();
        public int formulas;
        public int unavailable;
        public int errors;

        Report(String revision) {
            this.revision = revision;
        }

        void append(SheetSummary sheet) {
            sheets.add(sheet);
            formulas += sheet.formulas;
            unavailable += sheet.unavailable;
            errors += sheet.errors;
        }
    }

    /** 逐表汇总缓存状态，缺失坐标只提供有限示例。@author WangYunL */
    static final class SheetSummary {
        public final String name;
        public final List<String> examples = new ArrayList<>();
        public int formulas;
        public int unavailable;
        public int errors;

        SheetSummary(String name) {
            this.name = name;
        }
    }
}
