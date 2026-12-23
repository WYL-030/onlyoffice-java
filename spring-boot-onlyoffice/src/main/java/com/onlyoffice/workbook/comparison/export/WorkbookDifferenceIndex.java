package com.onlyoffice.workbook.comparison.export;

import com.onlyoffice.workbook.comparison.WorkbookComparisonResult;

import org.apache.poi.common.usermodel.HyperlinkType;
import org.apache.poi.ss.formula.SheetNameFormatter;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Hyperlink;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.CellReference;

import java.util.Arrays;
import java.util.List;

/** 根据实际导出顺序建立工作表索引，链接只指向同一文件中的明细。@author WangYunL */
final class WorkbookDifferenceIndex {
    private static final String[] HEADERS = {"范围", "原工作表", "新版工作表", "导出条数", "比较差异总数", "明细位置"};
    private static final int[] WIDTHS = {27, 30, 30, 15, 20, 20};

    private WorkbookDifferenceIndex() {
    }

    static void write(Sheet index, Sheet details, WorkbookComparisonResult result,
                      List<WorkbookComparisonResult.Change> changes, CellStyle heading, CellStyle ordinary) {
        int[] counts = new int[result.sheets.size()];
        int[] firstRows = new int[result.sheets.size()];
        Arrays.fill(firstRows, -1);
        for (int i = 0; i < changes.size(); i++) {
            int id = changes.get(i).sheetId;
            if (counts[id]++ == 0) {
                firstRows[id] = i + 1;
            }
        }
        Row header = index.createRow(0);
        for (int column = 0; column < HEADERS.length; column++) {
            cell(header, column, heading).setCellValue(HEADERS[column]);
            index.setColumnWidth(column, WIDTHS[column] * 256);
        }
        CellStyle linkStyle = index.getWorkbook().createCellStyle();
        linkStyle.cloneStyleFrom(ordinary);
        Font font = index.getWorkbook().createFont();
        font.setColor(IndexedColors.BLUE.getIndex());
        font.setUnderline(Font.U_SINGLE);
        linkStyle.setFont(font);
        for (WorkbookComparisonResult.SheetPair pair : result.sheets) {
            if (pair.count > 0) {
                writePair(index, details, pair, counts[pair.id], firstRows[pair.id], ordinary, linkStyle);
            }
        }
        index.createFreezePane(0, 1);
        index.setAutoFilter(new CellRangeAddress(0, index.getLastRowNum(), 0, HEADERS.length - 1));
    }

    private static void writePair(Sheet index, Sheet details, WorkbookComparisonResult.SheetPair pair, int exported,
                                  int firstRow, CellStyle ordinary, CellStyle linkStyle) {
        Row row = index.createRow(index.getLastRowNum() + 1);
        cell(row, 0, ordinary).setCellValue(pair.workbookScope ? "工作簿级与跨作用域" : "工作表");
        if (!pair.workbookScope) {
            cell(row, 1, ordinary).setCellValue(pair.originalName);
            cell(row, 2, ordinary).setCellValue(pair.revisedName);
        }
        cell(row, 3, ordinary).setCellValue(exported);
        cell(row, 4, ordinary).setCellValue(pair.count);
        if (firstRow >= 0) {
            Cell linkCell = cell(row, 5, linkStyle);
            Hyperlink link = index.getWorkbook().getCreationHelper().createHyperlink(HyperlinkType.DOCUMENT);
            link.setAddress(SheetNameFormatter.format(details.getSheetName()) + "!" + new CellReference(firstRow, 0).formatAsString());
            linkCell.setHyperlink(link);
            linkCell.setCellValue("第 " + (firstRow + 1) + " 行");
        }
    }

    private static Cell cell(Row row, int column, CellStyle style) {
        Cell cell = row.createCell(column);
        cell.setCellStyle(style);
        return cell;
    }
}
