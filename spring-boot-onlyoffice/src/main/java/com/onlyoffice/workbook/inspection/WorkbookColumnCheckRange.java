package com.onlyoffice.workbook.inspection;

import com.onlyoffice.workbook.xml.WorkbookRuleXml;

import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.CellReference;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** 范围与列字母校验由组合列查重和必填列检查共用。@author WangYunL */
public final class WorkbookColumnCheckRange {
    private static final int MAX_ROWS = 10000;
    private static final int MAX_COLUMNS = 16;
    private static final int MAX_RANGE_LENGTH = 24;
    private static final int MAX_RANGE_PARTS = 2;
    private static final int MAX_COLUMN_INPUT = 128;
    private static final Pattern COLUMN = Pattern.compile("[A-Z]{1,3}");

    private WorkbookColumnCheckRange() {
    }

    public static CellRangeAddress range(String value) {
        if (value.length() > MAX_RANGE_LENGTH) {
            throw invalidRange();
        }
        String[] bounds = value.trim().split(":", -1);
        if (bounds.length > MAX_RANGE_PARTS) {
            throw invalidRange();
        }
        CellReference first = WorkbookRuleXml.requireCell(bounds[0]);
        CellReference last = bounds.length == 1 ? first : WorkbookRuleXml.requireCell(bounds[1]);
        if (first.getCol() > last.getCol() || first.getRow() > last.getRow() || last.getRow() - first.getRow() >= MAX_ROWS) {
            throw invalidRange();
        }
        return new CellRangeAddress(first.getRow(), last.getRow(), first.getCol(), last.getCol());
    }

    static Set<Integer> columns(String value, CellRangeAddress range) {
        Set<Integer> result = new LinkedHashSet<>();
        if (value.length() > MAX_COLUMN_INPUT) {
            throw invalidColumns();
        }
        String[] labels = value.toUpperCase(Locale.ROOT).split("[,，]", -1);
        if (labels.length > MAX_COLUMNS) {
            throw invalidColumns();
        }
        for (String label : labels) {
            String name = label.trim();
            if (!COLUMN.matcher(name).matches()) {
                throw invalidColumns();
            }
            int index = CellReference.convertColStringToIndex(name);
            if (index < range.getFirstColumn() || index > range.getLastColumn() || !result.add(index)) {
                throw invalidColumns();
            }
        }
        return result;
    }

    private static ResponseStatusException invalidRange() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "请输入从左上到右下的工作表范围，例如 A1:D200，最多 10000 行");
    }

    private static ResponseStatusException invalidColumns() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "请输入范围内 1 至 16 个不重复的列字母，用逗号分隔");
    }
}
