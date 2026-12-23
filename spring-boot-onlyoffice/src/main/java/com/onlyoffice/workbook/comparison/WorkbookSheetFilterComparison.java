package com.onlyoffice.workbook.comparison;

import com.onlyoffice.workbook.comparison.WorkbookTableFilters.Worksheet;

import org.apache.poi.xssf.usermodel.XSSFSheet;

/** 比较已配对工作表保存的自动筛选和排序，保留各自范围供定位。@author WangYunL */
final class WorkbookSheetFilterComparison {
    static final String KIND = "sheet-filter";

    private WorkbookSheetFilterComparison() {
    }

    static void compare(WorkbookComparisonResult result, WorkbookComparisonResult.SheetPair sheet,
                        XSSFSheet original, XSSFSheet revised) {
        Worksheet before = WorkbookTableFilters.readWorksheet(original);
        Worksheet after = WorkbookTableFilters.readWorksheet(revised);
        if (before == null ? after == null : after != null && before.description.equals(after.description)) {
            return;
        }
        WorkbookComparisonResult.RangeLocation range = new WorkbookComparisonResult.RangeLocation(
            before == null ? null : before.address, after == null ? null : after.address);
        result.addRange(sheet, KIND, "工作表筛选与排序",
            WorkbookComparisonCell.structure(before == null ? null : before.description),
            WorkbookComparisonCell.structure(after == null ? null : after.description), range);
    }
}
