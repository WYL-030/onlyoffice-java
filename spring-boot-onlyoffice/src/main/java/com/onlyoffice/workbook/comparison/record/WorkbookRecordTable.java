package com.onlyoffice.workbook.comparison.record;

import com.onlyoffice.workbook.comparison.WorkbookComparisonCell;
import com.onlyoffice.workbook.comparison.WorkbookComparisonResult;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.util.CellAddress;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 从表头和数据行构造有序记录，同侧编号有歧义时返回原表位置。@author WangYunL */
final class WorkbookRecordTable {
    private static final int MAX_FIELDS = 256;
    private static final int MAX_KEY_VALUE = 200;
    private static final int HEADER_CAPACITY = 32;
    private static final int ROW_CAPACITY = 64;
    final XSSFSheet sheet;
    final int headerRow;
    final Map<String, Integer> columns;
    /** 记录模式只处理同名表头下的物理格，包含格式化空白格。@author WangYunL */
    private final Map<Integer, String> labels;
    final Map<List<String>, Entry> entries = new LinkedHashMap<>(ROW_CAPACITY);
    private final String side;
    final Set<Integer> selectedMarkColumns;

    private WorkbookRecordTable(XSSFSheet sheet, int headerRow, Map<String, Integer> columns, String side, WorkbookRecordOptions options) {
        this.sheet = sheet;
        this.headerRow = headerRow;
        this.columns = columns;
        this.labels = new HashMap<>(columns.size());
        columns.forEach((name, column) -> labels.put(column, name));
        this.side = side;
        this.selectedMarkColumns = options.compareFields.isEmpty() ? null : new HashSet<>();
        if (selectedMarkColumns != null) {
            columns.forEach((name, column) -> {
                if (options.includesField(name) || options.keys.contains(name)) {
                    selectedMarkColumns.add(column);
                }
            });
        }
    }

    static Map<String, Object> inspect(XSSFWorkbook book, WorkbookRecordOptions.Range range, String side) {
        XSSFSheet selected = sheet(book, range.sheet, side);
        Map<String, Integer> fields = columns(selected, range.header, side, false);
        List<String> names = new ArrayList<>(book.getNumberOfSheets());
        for (int index = 0; index < book.getNumberOfSheets(); index++) {
            names.add(book.getSheetName(index));
        }
        Map<String, Object> details = new LinkedHashMap<>(HEADER_CAPACITY);
        details.put("sheets", names);
        details.put("selectedSheet", selected.getSheetName());
        details.put("fields", fields.keySet());
        return details;
    }

    static WorkbookRecordTable read(XSSFWorkbook book, WorkbookRecordOptions.Range range, String side,
                                    WorkbookRecordOptions options, DataFormatter formatter) {
        WorkbookRecordTable table = open(book, range, side, options);
        table.readRows(range, options, formatter, null);
        return table;
    }

    /** 预检和实际比较共用表头、有效行及编号判断，预检可以收集多个问题。@author WangYunL */
    static WorkbookRecordTable check(XSSFWorkbook book, WorkbookRecordOptions.Range range, String side,
                                     WorkbookRecordOptions options, DataFormatter formatter, WorkbookRecordCheck result) {
        try {
            WorkbookRecordTable table = open(book, range, side, options);
            table.readRows(range, options, formatter, result);
            result.records = table.entries.size();
            return table;
        } catch (ResponseStatusException failure) {
            if (failure.getStatus() != HttpStatus.UNPROCESSABLE_ENTITY && failure.getStatus() != HttpStatus.BAD_REQUEST) {
                throw failure;
            }
            result.report(null, failure);
        }
        return null;
    }

    private static WorkbookRecordTable open(XSSFWorkbook book, WorkbookRecordOptions.Range range, String side, WorkbookRecordOptions options) {
        XSSFSheet sheet = sheet(book, range.sheet, side);
        Map<String, Integer> header = columns(sheet, range.header, side, true);
        if (!header.keySet().containsAll(options.keys)) {
            throw invalid(side, sheet, "所选编号列不在指定表头行中");
        }
        return new WorkbookRecordTable(sheet, range.header, header, side, options);
    }

    private static XSSFSheet sheet(XSSFWorkbook book, String name, String side) {
        XSSFSheet sheet = name.isEmpty() && book.getNumberOfSheets() > 0 ? book.getSheetAt(0) : book.getSheet(name);
        if (sheet == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, side + "工作表不存在");
        }
        return sheet;
    }

    private static Map<String, Integer> columns(XSSFSheet sheet, int header, String side, boolean strict) {
        Map<String, Integer> names = new LinkedHashMap<>(HEADER_CAPACITY);
        Row row = sheet.getRow(header - 1);
        if (row == null) {
            return names;
        }
        for (Cell cell : row) {
            if (cell.getCellType() == CellType.BLANK) {
                continue;
            }
            String name = cell.getCellType() == CellType.STRING ? cell.getStringCellValue().trim() : "";
            if (name.isEmpty() || name.length() > WorkbookRecordOptions.MAX_FIELD_NAME) {
                if (strict) {
                    throw invalid(side, sheet, cell.getAddress() + " 的表头应为 1 至 160 字符的文本", cell.getAddress());
                }
                continue;
            }
            Integer previous = names.putIfAbsent(name, cell.getColumnIndex());
            if (previous != null && strict) {
                throw invalid(side, sheet, cell.getAddress() + " 的表头名称重复", cell.getAddress(), new CellAddress(header - 1, previous));
            }
            if (names.size() > MAX_FIELDS) {
                throw WorkbookComparisonResult.tooLarge("按编号匹配每张表最多支持 256 个字段");
            }
        }
        return names;
    }

    /** 遍历实际数据格并定位无表头或编号不合法的行。@author WangYunL */
    private void readRows(WorkbookRecordOptions.Range range, WorkbookRecordOptions options, DataFormatter formatter, WorkbookRecordCheck check) {
        for (Row row : sheet) {
            int number = row.getRowNum() + 1;
            if (number <= headerRow || number > range.last) {
                continue;
            }
            try {
                Map<String, XSSFCell> cells = populated(row, labels);
                if (!cells.isEmpty()) {
                    addRow(number, options, cells, formatter);
                }
            } catch (ResponseStatusException failure) {
                if (check == null || failure.getStatus() != HttpStatus.UNPROCESSABLE_ENTITY) {
                    throw failure;
                }
                check.report(number, failure);
            }
        }
    }

    /** 只有已按编号配对的行会读取补充格式字段，不将纯格式空行当作记录。@author WangYunL */
    void addPhysicalFields(int number, Set<String> fields) {
        for (Cell cell : sheet.getRow(number - 1)) {
            String field = labels.get(cell.getColumnIndex());
            if (field != null) {
                fields.add(field);
            }
        }
    }

    private Map<String, XSSFCell> populated(Row row, Map<Integer, String> labels) {
        Map<String, XSSFCell> cells = new LinkedHashMap<>(Math.min(HEADER_CAPACITY, row.getPhysicalNumberOfCells()));
        for (Cell cell : row) {
            if (cell.getCellType() != CellType.BLANK) {
                String field = labels.get(cell.getColumnIndex());
                if (field == null) {
                    throw invalid(side, sheet, cell.getAddress() + " 所在列没有有效表头", cell.getAddress());
                }
                cells.put(field, (XSSFCell) cell);
            }
        }
        return cells;
    }

    private void addRow(int number, WorkbookRecordOptions options, Map<String, XSSFCell> cells, DataFormatter formatter) {
        List<String> keys = options.keys;
        List<String> identity = new ArrayList<>(keys.size());
        List<String> display = new ArrayList<>(keys.size());
        for (String field : keys) {
            XSSFCell source = cells.get(field);
            CellType type = source == null ? CellType.BLANK : source.getCellType();
            CellAddress address = new CellAddress(number - 1, columns.get(field));
            if (type != CellType.STRING && type != CellType.NUMERIC) {
                throw invalid(side, sheet, address + " 的编号必须是直接录入的文本或数字", address);
            }
            WorkbookComparisonCell cell = WorkbookComparisonCell.read(source, formatter);
            String key = identifier(cell.value, address);
            identity.add(options.identityKey(cell.type, key));
            display.add(field + " " + key + (type == CellType.NUMERIC ? "（数值）" : ""));
        }
        Entry earlier = entries.putIfAbsent(identity, new Entry(number, String.join(" · ", display), cells));
        if (earlier != null) {
            int column = columns.get(keys.get(0));
            throw invalid(side, sheet, "第 " + earlier.row + " 行与第 " + number + " 行的编号重复",
                new CellAddress(number - 1, column), new CellAddress(earlier.row - 1, column));
        }
    }

    private String identifier(String raw, CellAddress address) {
        String value = raw.trim();
        if (value.isEmpty() || value.length() > MAX_KEY_VALUE) {
            throw invalid(side, sheet, address + " 的编号为空或超过 200 字符", address);
        }
        return value;
    }

    private static ResponseStatusException invalid(String side, XSSFSheet sheet, String reason) {
        return invalid(side, sheet, reason, null, null);
    }

    private static ResponseStatusException invalid(String side, XSSFSheet sheet, String reason, CellAddress address) {
        return invalid(side, sheet, reason, address, null);
    }

    /** 保持正式比较的状态码和文案，编号检查可以读取坐标。@author WangYunL */
    private static ResponseStatusException invalid(String side, XSSFSheet sheet, String reason, CellAddress address,
                                                   CellAddress previous) {
        return new WorkbookRecordProblemException(side + "「" + sheet.getSheetName() + "」" + reason,
            address == null ? null : address.formatAsString(), previous == null ? null : previous.formatAsString());
    }

    /** 保存实际行号及字段单元格，便于同时返回两侧真实位置。@author WangYunL */
    static final class Entry {
        final int row;
        final String key;
        final Map<String, XSSFCell> cells;

        Entry(int row, String key, Map<String, XSSFCell> cells) {
            this.row = row;
            this.key = key;
            this.cells = cells;
        }
    }
}
