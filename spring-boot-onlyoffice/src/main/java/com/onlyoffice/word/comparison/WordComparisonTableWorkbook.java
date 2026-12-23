package com.onlyoffice.word.comparison;

import com.onlyoffice.workbook.xml.SpreadsheetDefaultStyle;

import org.apache.poi.ss.SpreadsheetVersion;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.BitSet;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/** 以对照网格生成两个工作表，保留合并区域并以文本写入所有值。@author WangYunL */
final class WordComparisonTableWorkbook {
    private static final SpreadsheetVersion FORMAT = SpreadsheetVersion.EXCEL2007;
    private static final int COLUMN_WIDTH = 18;

    private WordComparisonTableWorkbook() {}

    static byte[] write(ComparisonTableDetail.Side original, ComparisonTableDetail.Side revised, boolean markCurrent,
                        ComparisonTableGroup group)
        throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            CellStyle wrap = workbook.createCellStyle();
            wrap.setWrapText(true);
            if (original.table != null) {
                CellStyle accent = markCurrent ? accent(workbook, wrap, IndexedColors.ROSE) : null;
                add(workbook.createSheet("原稿"), original, wrap, accent, group);
            }
            if (revised.table != null) {
                CellStyle accent = markCurrent ? accent(workbook, wrap, IndexedColors.LIGHT_GREEN) : null;
                add(workbook.createSheet("新版"), revised, wrap, accent, group);
            }
            SpreadsheetDefaultStyle.addToNewWorkbook(workbook);
            workbook.write(out);
            return out.toByteArray();
        }
    }

    private static CellStyle accent(XSSFWorkbook workbook, CellStyle wrap, IndexedColors color) {
        CellStyle style = workbook.createCellStyle();
        style.cloneStyleFrom(wrap);
        style.setFillForegroundColor(color.getIndex());
        style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        return style;
    }

    private static void add(Sheet sheet, ComparisonTableDetail.Side side, CellStyle wrap, CellStyle accent,
                            ComparisonTableGroup group) {
        WordStructureLayout.Table table = side.table;
        int columns = WordTableExport.checkGrid(table);
        int rows = table.rows.size();
        if (columns > FORMAT.getMaxColumns() || rows > FORMAT.getMaxRows()) {
            throw limit();
        }
        sheet.setDefaultColumnWidth(COLUMN_WIDTH);
        for (int index = 0; index < rows; index++) {
            sheet.createRow(index);
        }
        Set<WordStructureLayout.Cell> highlights = group == null ? Collections.emptySet() : group.cells(table);
        List<ComparisonTableDetail.Region> cells = ComparisonTableDetail.regions(table, highlights);
        BitSet occupancy = new BitSet(rows * columns);
        for (ComparisonTableDetail.Region region : cells) {
            validate(region, rows, columns, occupancy);
            String value = WordTableExport.cellText(region);
            if (value.length() > FORMAT.getMaxTextLength()) {
                throw limit();
            }
            Cell cell = sheet.getRow(region.row).createCell(region.column);
            boolean changed = region.highlight || side.highlights(region);
            cell.setCellStyle(accent != null && changed ? accent : wrap);
            cell.setCellValue(value);
            if (region.width > 1 || region.height > 1) {
                sheet.addMergedRegionUnsafe(new CellRangeAddress(region.row, region.row + region.height - 1,
                    region.column, region.column + region.width - 1));
            }
        }
        Row last = sheet.getRow(rows - 1);
        if (last.getCell(columns - 1) == null) {
            last.createCell(columns - 1);
        }
    }

    /** 在有界网格内验证合并互不重叠，避免逐次扫描全部既有合并范围。@author WangYunL */
    private static void validate(ComparisonTableDetail.Region region, int rows, int columns, BitSet occupancy) {
        int lastRow = region.row + region.height;
        int lastColumn = region.column + region.width;
        if (lastRow > rows || lastColumn > columns) {
            throw invalid();
        }
        for (int row = region.row; row < lastRow; row++) {
            int start = row * columns + region.column;
            int end = row * columns + lastColumn;
            int used = occupancy.nextSetBit(start);
            if (used >= 0 && used < end) {
                throw invalid();
            }
            occupancy.set(start, end);
        }
    }

    private static ResponseStatusException limit() {
        return new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "表格行列或单元格文字超过 XLSX 上限，请尝试 CSV");
    }

    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "表格包含重叠或越界的合并区域");
    }
}
