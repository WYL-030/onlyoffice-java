package com.onlyoffice.word.comparison;

import com.onlyoffice.word.comparison.WordStructureLayout.Cell;
import com.onlyoffice.word.comparison.WordStructureLayout.Table;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 以首次打开的实际表格为范围，建立稳定的表内差异顺序。@author WangYunL */
public final class ComparisonTableGroup {
    final List<String> ids = new ArrayList<>();
    final String scope;
    private final Map<Table, Set<Cell>> changedCells = new HashMap<>(4);

    private ComparisonTableGroup(String scope) {
        this.scope = scope;
    }

    public static ComparisonTableGroup from(ComparisonNavigation navigation, ComparisonTableDetail anchor) {
        Table original = anchor.tableFor(true);
        Table revised = anchor.tableFor(false);
        ComparisonTableGroup group = new ComparisonTableGroup(scope(original, revised));
        for (Map<String, String> row : navigation.getChanges()) {
            String id = row.get("id");
            ComparisonTableDetail detail = navigation.table(id);
            if (detail != null && detail.isText() && scoped(original, revised, detail)) {
                group.ids.add(id);
                group.add(detail.changedCell(true));
                group.add(detail.changedCell(false));
            }
        }
        return group;
    }

    public boolean contains(String id) {
        return ids.contains(id);
    }

    Set<Cell> cells(Table table) {
        return changedCells.getOrDefault(table, java.util.Collections.emptySet());
    }

    private void add(Cell cell) {
        if (cell != null) {
            changedCells.computeIfAbsent(cell.table, ignored -> new HashSet<>(16)).add(cell);
        }
    }

    private static String scope(Table original, Table revised) {
        if (original != null && revised != null) {
            return "both";
        }
        return original != null ? "original" : "revised";
    }

    /** 至少共享一侧真实表格；已知的另一侧属于不同表格时不得混入。@author WangYunL */
    private static boolean scoped(Table original, Table revised, ComparisonTableDetail detail) {
        Table left = detail.tableFor(true);
        Table right = detail.tableFor(false);
        boolean shared = (original != null && original == left) || (revised != null && revised == right);
        return shared && compatible(original, left) && compatible(revised, right);
    }

    private static boolean compatible(Table anchor, Table candidate) {
        return anchor == null || candidate == null || anchor == candidate;
    }
}
