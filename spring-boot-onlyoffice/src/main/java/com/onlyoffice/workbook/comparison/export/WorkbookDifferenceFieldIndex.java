package com.onlyoffice.workbook.comparison.export;

import com.onlyoffice.workbook.comparison.WorkbookComparisonResult;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellRangeAddress;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 为指定字段的核对表保留完整范围及实际导出数量，零差异字段也有记录。@author WangYunL */
final class WorkbookDifferenceFieldIndex {
    private static final String[] HEADERS = {"比较字段", "比较差异总数", "本次导出条数"};
    private static final int[] WIDTHS = {44, 20, 20};

    private WorkbookDifferenceFieldIndex() {
    }

    static void write(Sheet sheet, Set<String> fields, List<WorkbookComparisonResult.Change> all,
                      List<WorkbookComparisonResult.Change> exported, CellStyle header, CellStyle ordinary) {
        Map<String, Integer> counts = countFields(all, fields.size());
        Map<String, Integer> included = countFields(exported, fields.size());
        Row headings = sheet.createRow(0);
        for (int i = 0; i < HEADERS.length; i++) {
            cell(headings, i, header).setCellValue(HEADERS[i]);
            sheet.setColumnWidth(i, WIDTHS[i] * 256);
        }
        int index = 1;
        for (String field : fields) {
            Row row = sheet.createRow(index++);
            cell(row, 0, ordinary).setCellValue(field);
            cell(row, 1, ordinary).setCellValue(counts.getOrDefault(field, 0));
            cell(row, 2, ordinary).setCellValue(included.getOrDefault(field, 0));
        }
        sheet.createFreezePane(0, 1);
        sheet.setAutoFilter(new CellRangeAddress(0, fields.size(), 0, HEADERS.length - 1));
    }

    private static Map<String, Integer> countFields(List<WorkbookComparisonResult.Change> changes, int fieldCount) {
        Map<String, Integer> result = new HashMap<>(Math.min(changes.size(), fieldCount));
        for (WorkbookComparisonResult.Change change : changes) {
            if (change.record != null && change.record.field != null) {
                result.merge(change.record.field, 1, Integer::sum);
            }
        }
        return result;
    }

    private static Cell cell(Row row, int column, CellStyle style) {
        Cell cell = row.createCell(column);
        cell.setCellStyle(style);
        return cell;
    }
}
