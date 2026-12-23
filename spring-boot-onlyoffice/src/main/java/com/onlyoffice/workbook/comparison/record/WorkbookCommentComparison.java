package com.onlyoffice.workbook.comparison.record;

import com.onlyoffice.workbook.comparison.WorkbookComparisonResult;
import com.onlyoffice.workbook.inspection.WorkbookCellCommentReader;
import com.onlyoffice.workbook.inspection.WorkbookCellComments;
import com.onlyoffice.workbook.inspection.WorkbookCellComments.Difference;
import com.onlyoffice.workbook.inspection.WorkbookCellComments.Group;

import org.apache.poi.ss.util.CellAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.IOException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** 按实际单元格或已配对的记录字段核对批注，沿用现有差异和定位接口。@author WangYunL */
public final class WorkbookCommentComparison {
    private WorkbookCommentComparison() {
    }

    public static void compare(WorkbookComparisonResult result, XSSFWorkbook before, XSSFWorkbook after) throws IOException {
        WorkbookCellCommentReader original = new WorkbookCellCommentReader(before);
        WorkbookCellCommentReader revised = new WorkbookCellCommentReader(after);
        for (WorkbookComparisonResult.SheetPair pair : result.sheets) {
            Map<CellAddress, Group> left = read(before, original, pair.originalName);
            Map<CellAddress, Group> right = read(after, revised, pair.revisedName);
            Set<CellAddress> addresses = new TreeSet<>(left.keySet());
            addresses.addAll(right.keySet());
            for (CellAddress address : addresses) {
                Difference difference = WorkbookCellComments.difference(left.get(address), right.get(address));
                if (difference != null) {
                    result.add(pair, WorkbookCellComments.KIND, address.formatAsString(),
                        difference.label, difference.before, difference.after);
                }
            }
        }
    }

    private static Map<CellAddress, Group> read(XSSFWorkbook book, WorkbookCellCommentReader reader, String sheet) throws IOException {
        return sheet == null ? Collections.emptyMap() : reader.read(book.getSheet(sheet)).cells;
    }

    /** 将批注索引到记录字段而非整张表的固定地址，支持编号排序与跨表匹配。@author WangYunL */
    static final class RecordComments {
        private final WorkbookRecordTable left;
        private final WorkbookRecordTable right;
        private final Map<Integer, Map<String, Group>> original;
        private final Map<Integer, Map<String, Group>> revised;

        RecordComments(WorkbookRecordTable left, WorkbookRecordTable right, WorkbookRecordOptions options) throws IOException {
            this.left = left;
            this.right = right;
            original = project(left, options);
            revised = project(right, options);
        }

        void compare(WorkbookComparisonResult result, WorkbookComparisonResult.SheetPair pair,
                     WorkbookRecordTable.Entry before, WorkbookRecordTable.Entry after) {
            Map<String, Group> oldFields = at(original, before);
            Map<String, Group> newFields = at(revised, after);
            if (oldFields.isEmpty() && newFields.isEmpty()) {
                return;
            }
            Set<String> fields = new LinkedHashSet<>(oldFields.keySet());
            fields.addAll(newFields.keySet());
            String key = before == null ? after.key : before.key;
            for (String field : fields) {
                Difference difference = WorkbookCellComments.difference(oldFields.get(field), newFields.get(field));
                if (difference != null) {
                    WorkbookComparisonResult.RecordLocation location = new WorkbookComparisonResult.RecordLocation(key, field,
                        address(before, left.columns.get(field)), address(after, right.columns.get(field)));
                    result.addRecord(pair, WorkbookCellComments.KIND, difference.label, difference.before, difference.after, location);
                }
            }
        }

        private static Map<Integer, Map<String, Group>> project(WorkbookRecordTable table, WorkbookRecordOptions options) throws IOException {
            Map<Integer, String> headers = new LinkedHashMap<>();
            table.columns.forEach((name, index) -> headers.put(index, name));
            WorkbookCellComments comments = new WorkbookCellCommentReader(table.sheet.getWorkbook()).read(table.sheet);
            Map<Integer, Map<String, Group>> rows = new LinkedHashMap<>();
            comments.cells.forEach((address, group) -> {
                String name = headers.get(address.getColumn());
                if (name != null && options.includesField(name)) {
                    rows.computeIfAbsent(address.getRow() + 1, key -> new LinkedHashMap<>()).put(name, group);
                }
            });
            return rows;
        }

        private static Map<String, Group> at(Map<Integer, Map<String, Group>> rows, WorkbookRecordTable.Entry entry) {
            return entry == null ? Collections.emptyMap() : rows.getOrDefault(entry.row, Collections.emptyMap());
        }

        private static String address(WorkbookRecordTable.Entry entry, Integer column) {
            return entry == null || column == null ? null : new CellAddress(entry.row - 1, column).formatAsString();
        }
    }
}
