package com.onlyoffice.workbook.comparison;

import com.onlyoffice.workbook.comparison.WorkbookStructuredTableReader.Column;
import com.onlyoffice.workbook.comparison.WorkbookStructuredTableReader.Table;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.StringJoiner;
import java.util.function.BiConsumer;
import java.util.function.Function;

/** 对照格式化表格和列设置，优先匹配名称并保留双侧真实位置。@author WangYunL */
final class WorkbookStructuredTableComparison {
    static final String KIND = "formatted-table";
    private static final String NEW_TABLE = "新增格式化表格";
    private static final String REMOVED_TABLE = "删除格式化表格";
    private static final String NEW_COLUMN = "新增表格列";
    private static final String REMOVED_COLUMN = "删除表格列";
    private static final String COLUMN_POSITION = "列顺序";
    private final WorkbookComparisonResult result;

    private WorkbookStructuredTableComparison(WorkbookComparisonResult result) {
        this.result = result;
    }

    static void compare(WorkbookComparisonResult result, XSSFWorkbook original, XSSFWorkbook revised) {
        WorkbookStructuredTableComparison comparison = new WorkbookStructuredTableComparison(result);
        Set<Table> before = new LinkedHashSet<>(WorkbookStructuredTableReader.read(original, name -> result.includesSheet(name, true)));
        Set<Table> after = new LinkedHashSet<>(WorkbookStructuredTableReader.read(revised, name -> result.includesSheet(name, false)));
        match(before, after, Table::nameKey, comparison::table);
        match(before, after, Table::locationKey, comparison::table);
        before.forEach(table -> comparison.emit(table, null, null, null, REMOVED_TABLE, full(table), null));
        after.forEach(table -> comparison.emit(null, table, null, null, NEW_TABLE, null, full(table)));
    }

    private void table(Table before, Table after) {
        Set<String> changed = changed(before.groups, after.groups);
        if (!changed.isEmpty()) {
            emit(before, after, null, null, "表格 · " + String.join("、", changed),
                tableCell(before, changed), tableCell(after, changed));
        }
        columns(before, after);
    }

    private void columns(Table before, Table after) {
        Set<Column> left = new LinkedHashSet<>(before.columns);
        Set<Column> right = new LinkedHashSet<>(after.columns);
        List<ColumnPair> matches = new ArrayList<>();
        match(left, right, Column::key, (first, second) -> matches.add(new ColumnPair(first, second)));
        matchSingleRename(before, after, left, right, matches);

        matches.sort(Comparator.comparingInt(pair -> pair.original.index));
        List<ColumnPair> revisedOrder = new ArrayList<>(matches);
        revisedOrder.sort(Comparator.comparingInt(pair -> pair.revised.index));
        for (int i = 0; i < matches.size(); i++) {
            ColumnPair pair = matches.get(i);
            Set<String> changed = changed(pair.original.groups, pair.revised.groups);
            if (revisedOrder.get(i) != pair) {
                changed.add(COLUMN_POSITION);
            }
            if (!changed.isEmpty()) {
                emit(before, after, pair.original, pair.revised, "表格列 · " + String.join("、", changed),
                    columnCell(before, pair.original, changed), columnCell(after, pair.revised, changed));
            }
        }
        left.forEach(column -> emit(before, after, column, null, REMOVED_COLUMN, columnCell(before, column, column.groups.keySet()), null));
        right.forEach(column -> emit(before, after, null, column, NEW_COLUMN, null, columnCell(after, column, column.groups.keySet())));
    }

    /** 仅在列总数相同且唯一剩余列占据同一位置时合为列名变更。@author WangYunL */
    private static void matchSingleRename(Table before, Table after, Set<Column> left, Set<Column> right, List<ColumnPair> matches) {
        boolean unique = left.size() == 1 && right.size() == 1;
        if (!unique || before.columns.size() != after.columns.size()) {
            return;
        }
        Column first = left.iterator().next();
        Column second = right.iterator().next();
        if (first.index == second.index) {
            matches.add(new ColumnPair(first, second));
            left.clear();
            right.clear();
        }
    }

    private static <T> void match(Set<T> before, Set<T> after, Function<T, String> identity, BiConsumer<T, T> matched) {
        Map<String, List<T>> left = group(before, identity);
        Map<String, List<T>> right = group(after, identity);
        left.forEach((key, existing) -> {
            List<T> replacements = right.get(key);
            boolean unique = replacements != null && existing.size() == 1 && replacements.size() == 1;
            if (unique) {
                T first = existing.get(0);
                T second = replacements.get(0);
                before.remove(first);
                after.remove(second);
                matched.accept(first, second);
            }
        });
    }

    private static <T> Map<String, List<T>> group(Set<T> rows, Function<T, String> identity) {
        Map<String, List<T>> groups = new LinkedHashMap<>();
        for (T row : rows) {
            groups.computeIfAbsent(identity.apply(row), key -> new ArrayList<>()).add(row);
        }
        return groups;
    }

    private static Set<String> changed(Map<String, String> before, Map<String, String> after) {
        Set<String> result = new LinkedHashSet<>();
        before.forEach((group, value) -> {
            if (!Objects.equals(value, after.get(group))) {
                result.add(group);
            }
        });
        return result;
    }

    private static WorkbookComparisonCell full(Table table) {
        StringJoiner columns = new StringJoiner("、");
        table.columns.forEach(column -> columns.add(column.name));
        StringJoiner values = new StringJoiner("\n");
        append(values, table.groups, table.groups.keySet());
        values.add("列 · " + columns);
        return WorkbookComparisonCell.structure(values.toString());
    }

    private static WorkbookComparisonCell tableCell(Table table, Set<String> changed) {
        StringJoiner text = new StringJoiner("\n");
        append(text, table.groups, changed);
        return WorkbookComparisonCell.structure(text.toString());
    }

    private static WorkbookComparisonCell columnCell(Table table, Column column, Set<String> changed) {
        StringJoiner text = new StringJoiner("\n");
        text.add("表格 · " + table.name);
        text.add("第 " + (column.index + 1) + " 列 · " + column.name);
        append(text, column.groups, changed);
        return WorkbookComparisonCell.structure(text.toString());
    }

    private static void append(StringJoiner lines, Map<String, String> values, Set<String> keys) {
        for (String key : keys) {
            String text = values.get(key);
            if (text != null) {
                lines.add(key + " · " + text);
            }
        }
    }

    private void emit(Table before, Table after, Column originalColumn, Column revisedColumn, String label,
                      WorkbookComparisonCell original, WorkbookComparisonCell revised) {
        Table main = original == null ? after : before;
        Column column = original == null ? revisedColumn : originalColumn;
        WorkbookComparisonResult.RangeLocation range = new WorkbookComparisonResult.RangeLocation(
            original == null ? null : before.target(originalColumn), revised == null ? null : after.target(revisedColumn),
            original == null ? null : before.sheet, revised == null ? null : after.sheet);
        String item = column == null ? main.name : main.name + " / " + column.name;
        result.addRange(result.sheetFor(main.sheet, original != null), KIND, item, label, original, revised, range);
    }

    /** 已配对的列用于比较相对顺序，新增列产生的位置变化无需额外标记。@author WangYunL */
    private static final class ColumnPair {
        final Column original;
        final Column revised;

        ColumnPair(Column original, Column revised) {
            this.original = original;
            this.revised = revised;
        }
    }
}
