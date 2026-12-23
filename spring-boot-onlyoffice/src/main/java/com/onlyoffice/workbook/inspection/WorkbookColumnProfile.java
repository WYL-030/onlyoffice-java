package com.onlyoffice.workbook.inspection;

import com.onlyoffice.workbook.xml.WorkbookRuleXml;

import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFRow;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 汇总一列保存值，区分文字、数值、布尔值与不可用值。@author WangYunL */
final class WorkbookColumnProfile {
    private static final long MAX_TEXT = 2000000;

    private WorkbookColumnProfile() {
    }

    static Report inspect(XSSFWorkbook book, String sheet, String definition, boolean header, boolean excludeHidden) {
        XSSFSheet source = book.getSheetAt(WorkbookRuleXml.requireSheet(book, sheet));
        CellRangeAddress range = WorkbookColumnCheckRange.range(definition);
        if (range.getFirstColumn() != range.getLastColumn()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择同一列的连续范围，例如 C1:C200");
        }
        Report result = new Report(source.getSheetName(), range.formatAsString());
        Map<Kind, Map<String, Entry>> values = new EnumMap<>(Kind.class);
        long characters = 0;
        int column = range.getFirstColumn();
        int start = range.getFirstRow() + (header ? 1 : 0);
        for (int row = start; row <= range.getLastRow(); row++) {
            XSSFRow current = source.getRow(row);
            if (excludeHidden && current != null && current.getZeroHeight()) {
                result.hiddenRows++;
                continue;
            }
            XSSFCell cell = current == null ? null : current.getCell(column);
            Value value = value(cell);
            characters += value.text.length();
            if (characters > MAX_TEXT) {
                throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "列值文本总量过大，请缩小统计范围");
            }
            Map<String, Entry> group = values.computeIfAbsent(value.kind, ignored -> new LinkedHashMap<>(16));
            int firstRow = row;
            Entry entry = group.computeIfAbsent(value.text, ignored -> new Entry(value, firstRow, column));
            entry.count++;
            result.checkedRows++;
            result.counts.merge(value.kind, 1, Integer::sum);
        }
        values.values().forEach(group -> result.entries.addAll(group.values()));
        result.entries.sort(Comparator.comparingInt((Entry entry) -> entry.count).reversed().thenComparingInt(entry -> entry.firstRow));
        return result;
    }

    private static Value value(XSSFCell cell) {
        if (cell == null) {
            return Value.EMPTY;
        }
        CellType type = cell.getCellType();
        if (type == CellType.FORMULA) {
            type = cell.getCachedFormulaResultType();
            if (WorkbookRequiredColumns.cacheMissing(cell, type)) {
                return Value.UNCACHED;
            }
        }
        if (WorkbookRequiredColumns.blank(cell, type)) {
            return Value.EMPTY;
        }
        switch (type) {
            case STRING:
                return new Value(Kind.TEXT, cell.getStringCellValue());
            case NUMERIC:
                return new Value(Kind.NUMBER, BigDecimal.valueOf(cell.getNumericCellValue()).stripTrailingZeros().toPlainString());
            case BOOLEAN:
                return new Value(Kind.BOOLEAN, Boolean.toString(cell.getBooleanCellValue()));
            case ERROR:
                String error = cell.getRawValue();
                return new Value(Kind.ERROR, error == null ? "" : error);
            default:
                return Value.EMPTY;
        }
    }

    /** 稳定的接口类型，异常状态也可以作为筛选项。@author WangYunL */
    enum Kind {
        /** 单元格中的文本。 */
        TEXT,
        /** 保存的数值。 */
        NUMBER,
        /** 保存的布尔值。 */
        BOOLEAN,
        /** 缺格、空白及保存的空白文本。 */
        BLANK,
        /** 保存的电子表格错误值。 */
        ERROR,
        /** 公式没有保存结果。 */
        UNCACHED
    }

    /** 分组键保留完整原始文本。@author WangYunL */
    private static final class Value {
        private static final Value EMPTY = new Value(Kind.BLANK, "");
        private static final Value UNCACHED = new Value(Kind.UNCACHED, "");
        final Kind kind;
        final String text;

        private Value(Kind kind, String text) {
            this.kind = kind;
            this.text = text;
        }
    }

    /** 一组只返回一个首次出现的实际单元格位置。@author WangYunL */
    static final class Entry {
        public final Kind kind;
        public final String value;
        public final String first;
        public int count;
        final int firstRow;

        private Entry(Value key, int row, int column) {
            kind = key.kind;
            value = key.text;
            first = new CellReference(row, column).formatAsString();
            firstRow = row;
        }
    }

    /** 行数和类型统计均以实际参与的单元格为准。@author WangYunL */
    static final class Report {
        public final String sheet;
        public final String range;
        public final Map<Kind, Integer> counts = new EnumMap<>(Kind.class);
        public final List<Entry> entries = new ArrayList<>();
        public int checkedRows;
        public int hiddenRows;

        private Report(String sheet, String range) {
            this.sheet = sheet;
            this.range = range;
        }
    }
}
