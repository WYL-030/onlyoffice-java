package com.onlyoffice.workbook.inspection;

import com.onlyoffice.workbook.xml.WorkbookRuleXml;

import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFRow;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 在已保存的工作表中复核组合键，返回实际行号供核对。@author WangYunL */
final class WorkbookDuplicateRows {
    private static final int MAX_TEXT = 2000000;

    private WorkbookDuplicateRows() {
    }

    static Report inspect(XSSFWorkbook book, String sheet, String definition, String keys, boolean header) {
        XSSFSheet source = book.getSheetAt(WorkbookRuleXml.requireSheet(book, sheet));
        // 复用同一套选区校验，查重规则仍在本类处理。@author WangYunL
        CellRangeAddress range = WorkbookColumnCheckRange.range(definition);
        Set<Integer> columns = WorkbookColumnCheckRange.columns(keys, range);
        Report result = new Report(source.getSheetName(), range.formatAsString());
        Map<List<Object>, Integer> seen = new HashMap<>(range.getLastRow() - range.getFirstRow() + 1);
        Set<Integer> groups = new LinkedHashSet<>();
        int text = 0;
        int start = range.getFirstRow() + (header ? 1 : 0);
        for (int index = start; index <= range.getLastRow(); index++) {
            List<Object> key = key(source.getRow(index), columns);
            if (key.isEmpty()) {
                result.skipped++;
                continue;
            }
            result.checked++;
            text += key.stream().filter(String.class::isInstance).mapToInt(value -> ((String) value).length()).sum();
            if (text > MAX_TEXT) {
                throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "查重列的文本总量过大，请缩小检查范围");
            }
            int row = index + 1;
            Integer first = seen.putIfAbsent(key, row);
            if (first != null) {
                groups.add(first);
                result.duplicates.add(new Match(first, row));
            }
        }
        result.groups = groups.size();
        return result;
    }

    private static List<Object> key(XSSFRow row, Set<Integer> columns) {
        List<Object> parts = new ArrayList<>(columns.size());
        if (row != null) {
            for (Integer column : columns) {
                Object value = value(row.getCell(column));
                if (value == null) {
                    parts.clear();
                    break;
                }
                parts.add(value);
            }
        }
        return parts;
    }

    /** 保持文本、数值和布尔类型的区别，公式只参与已保存的有效结果。@author WangYunL */
    private static Object value(XSSFCell cell) {
        if (cell == null) {
            return null;
        }
        CellType type = cell.getCellType();
        if (type == CellType.FORMULA) {
            if (cell.getRawValue() == null || cell.getRawValue().isEmpty()) {
                return null;
            }
            type = cell.getCachedFormulaResultType();
        }
        switch (type) {
            case STRING:
                String text = cell.getStringCellValue();
                return text.trim().isEmpty() ? null : text;
            case NUMERIC:
                return cell.getNumericCellValue() + 0.0;
            case BOOLEAN:
                return cell.getBooleanCellValue();
            default:
                return null;
        }
    }


    /** 一条匹配记录对应一行重复数据。@author WangYunL */
    static final class Match {
        public final int first;
        public final int row;

        private Match(int first, int row) {
            this.first = first;
            this.row = row;
        }
    }

    /** 返回行号及实际参与查重的行数。@author WangYunL */
    static final class Report {
        public final String sheet;
        public final String range;
        public final List<Match> duplicates = new ArrayList<>();
        public int checked;
        public int skipped;
        public int groups;

        private Report(String sheet, String range) {
            this.sheet = sheet;
            this.range = range;
        }
    }
}
