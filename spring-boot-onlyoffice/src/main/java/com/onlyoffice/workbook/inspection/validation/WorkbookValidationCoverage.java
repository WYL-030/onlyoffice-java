package com.onlyoffice.workbook.inspection.validation;

import com.onlyoffice.workbook.inspection.WorkbookColumnCheckRange;
import com.onlyoffice.workbook.xml.WorkbookRuleXml;

import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFChartSheet;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;

/** 按已保存的验证声明计算录入区覆盖，使用差分累计重叠范围。@author WangYunL */
public final class WorkbookValidationCoverage {
    private static final int MAX_CELLS = 100000;
    private static final int MAX_EXAMPLES = 200;

    private WorkbookValidationCoverage() {
    }

    public static Report inspect(XSSFWorkbook workbook, String sheetName, String input) {
        XSSFSheet sheet = workbook.getSheetAt(WorkbookRuleXml.requireSheet(workbook, sheetName));
        if (sheet instanceof XSSFChartSheet) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择普通工作表");
        }
        CellRangeAddress area = WorkbookColumnCheckRange.range(input);
        int rows = area.getLastRow() - area.getFirstRow() + 1;
        int columns = area.getLastColumn() - area.getFirstColumn() + 1;
        if ((long) rows * columns > MAX_CELLS) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "验证覆盖检查最多支持 100000 个单元格");
        }
        int stride = columns + 1;
        int[] coverage = new int[(rows + 1) * stride];
        for (WorkbookDataValidationReader.Rule rule : WorkbookDataValidationReader.read(sheet).rules) {
            if (rule.restrictsValues) {
                for (String range : rule.scope) {
                    mark(coverage, stride, area, CellRangeAddress.valueOf(range));
                }
            }
        }
        return summarize(sheetName, area, coverage, stride, rows, columns);
    }

    /** 先裁切到录入区，再用四个角标记覆盖增量。@author WangYunL */
    private static void mark(int[] coverage, int stride, CellRangeAddress area, CellRangeAddress source) {
        int left = Math.max(0, source.getFirstColumn() - area.getFirstColumn());
        int top = Math.max(0, source.getFirstRow() - area.getFirstRow());
        int right = clippedLast(source.getLastColumn(), area.getLastColumn()) - area.getFirstColumn();
        int bottom = clippedLast(source.getLastRow(), area.getLastRow()) - area.getFirstRow();
        if (left <= right && top <= bottom) {
            coverage[top * stride + left]++;
            coverage[top * stride + right + 1]--;
            coverage[(bottom + 1) * stride + left]--;
            coverage[(bottom + 1) * stride + right + 1]++;
        }
    }

    private static int clippedLast(int source, int limit) {
        return source < 0 ? limit : Math.min(source, limit);
    }

    private static Report summarize(String sheet, CellRangeAddress area, int[] coverage, int stride, int rows, int columns) {
        Report result = new Report(sheet, area, rows * columns);
        for (int row = 0; row < rows; row++) {
            int open = -1;
            int horizontal = 0;
            for (int column = 0; column < columns; column++) {
                int index = row * stride + column;
                horizontal += coverage[index];
                coverage[index] = horizontal + (row == 0 ? 0 : coverage[index - stride]);
                if (coverage[index] == 0) {
                    result.uncovered++;
                    if (open < 0) {
                        open = column;
                    }
                } else if (open >= 0) {
                    result.add(area, row, open, column - 1);
                    open = -1;
                }
            }
            if (open >= 0) {
                result.add(area, row, open, columns - 1);
            }
        }
        return result;
    }

    /** 未覆盖数量始终完整，位置样例按行合并并限制返回量。@author WangYunL */
    public static final class Report {
        public final String sheet;
        public final String range;
        public final int cells;
        public final List<String> gaps = new ArrayList<>();
        public int uncovered;
        public int gapRanges;

        Report(String sheet, CellRangeAddress area, int cells) {
            this.sheet = sheet;
            this.range = area.formatAsString();
            this.cells = cells;
        }

        private void add(CellRangeAddress area, int row, int left, int right) {
            gapRanges++;
            if (gaps.size() < MAX_EXAMPLES) {
                int absoluteRow = area.getFirstRow() + row;
                int firstColumn = area.getFirstColumn();
                gaps.add(new CellRangeAddress(absoluteRow, absoluteRow, firstColumn + left, firstColumn + right).formatAsString());
            }
        }
    }
}
