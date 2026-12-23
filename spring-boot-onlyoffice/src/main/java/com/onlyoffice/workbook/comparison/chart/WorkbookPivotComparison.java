package com.onlyoffice.workbook.comparison.chart;

import com.onlyoffice.workbook.comparison.WorkbookComparisonCell;
import com.onlyoffice.workbook.comparison.WorkbookComparisonResult;
import com.onlyoffice.workbook.comparison.chart.WorkbookPivotReader.Table;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.StringJoiner;
import java.util.function.Function;

/** 匹配透视表及其统计定义，保留两侧工作表的实际显示范围。@author WangYunL */
public final class WorkbookPivotComparison {
    static final String KIND = "pivot-table";
    private static final String ADDED = "新增数据透视表";
    private static final String REMOVED = "删除数据透视表";
    private static final String EMPTY = "";
    private final WorkbookComparisonResult result;
    private final Set<Table> original;
    private final Set<Table> revised;

    private WorkbookPivotComparison(WorkbookComparisonResult result, XSSFWorkbook before, XSSFWorkbook after) throws IOException {
        this.result = result;
        original = new LinkedHashSet<>(WorkbookPivotReader.read(before, name -> result.includesSheet(name, true)));
        revised = new LinkedHashSet<>(WorkbookPivotReader.read(after, name -> result.includesSheet(name, false)));
    }

    public static void compare(WorkbookComparisonResult result, XSSFWorkbook before, XSSFWorkbook after) throws IOException {
        WorkbookPivotComparison comparison = new WorkbookPivotComparison(result, before, after);
        comparison.match(Table::sheetNameKey);
        comparison.match(Table::nameKey);
        comparison.match(Table::locationKey);
        comparison.original.forEach(table -> comparison.emit(table, null, REMOVED, cell(table, table.fields.keySet()), null));
        comparison.revised.forEach(table -> comparison.emit(null, table, ADDED, null, cell(table, table.fields.keySet())));
    }

    /** 先在同一工作表匹配，跨表和重命名时仅接受唯一的匹配依据。@author WangYunL */
    private void match(Function<Table, String> identity) {
        Map<String, List<Table>> before = index(original, identity);
        Map<String, List<Table>> after = index(revised, identity);
        before.forEach((key, left) -> {
            List<Table> right = after.get(key);
            boolean unique = right != null && left.size() == 1 && right.size() == 1;
            if (unique) {
                Table first = left.get(0);
                Table second = right.get(0);
                original.remove(first);
                revised.remove(second);
                paired(first, second);
            }
        });
    }

    private static Map<String, List<Table>> index(Set<Table> tables, Function<Table, String> identity) {
        Map<String, List<Table>> values = new LinkedHashMap<>();
        for (Table table : tables) {
            String key = identity.apply(table);
            if (!EMPTY.equals(key)) {
                values.computeIfAbsent(key, name -> new ArrayList<>()).add(table);
            }
        }
        return values;
    }

    private void paired(Table before, Table after) {
        Set<String> changed = new LinkedHashSet<>();
        before.fields.forEach((group, value) -> {
            if (!Objects.equals(value, after.fields.get(group))) {
                changed.add(group);
            }
        });
        if (!changed.isEmpty()) {
            emit(before, after, "数据透视表 · " + String.join("、", changed), cell(before, changed), cell(after, changed));
        }
    }

    private static WorkbookComparisonCell cell(Table table, Set<String> groups) {
        StringJoiner details = new StringJoiner("\n");
        details.add("数据透视表 · " + table.name);
        for (String group : groups) {
            details.add(group + " · " + table.fields.get(group));
        }
        return WorkbookComparisonCell.structure(details.toString());
    }

    private void emit(Table before, Table after, String label, WorkbookComparisonCell left, WorkbookComparisonCell right) {
        Table table = before == null ? after : before;
        WorkbookComparisonResult.RangeLocation range = new WorkbookComparisonResult.RangeLocation(
            address(before), address(after), before == null ? null : before.sheet, after == null ? null : after.sheet);
        result.addRange(result.sheetFor(table.sheet, before != null), KIND, table.name, label, left, right, range);
    }

    private static String address(Table table) {
        return table == null || table.range.isEmpty() ? null : table.range;
    }
}
