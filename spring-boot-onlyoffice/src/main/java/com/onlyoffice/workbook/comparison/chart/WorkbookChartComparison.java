package com.onlyoffice.workbook.comparison.chart;

import com.onlyoffice.workbook.comparison.WorkbookComparisonCell;
import com.onlyoffice.workbook.comparison.WorkbookComparisonResult;
import com.onlyoffice.workbook.comparison.chart.WorkbookChartReader.Chart;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.StringJoiner;
import java.util.function.Function;
import java.util.function.Predicate;

/** 将同一图表的定义和工作表位置变化汇总，保留双侧的真实锚点。@author WangYunL */
public final class WorkbookChartComparison {
    static final String KIND = "chart";
    private static final String NEW_CHART = "新增图表";
    private static final String REMOVED_CHART = "删除图表";
    private static final String PLACEMENT = "位置和尺寸";
    private final WorkbookComparisonResult result;
    private final Set<Chart> original;
    private final Set<Chart> revised;

    private WorkbookChartComparison(WorkbookComparisonResult result, XSSFWorkbook before, XSSFWorkbook after) throws IOException {
        this.result = result;
        original = charts(before, name -> result.includesSheet(name, true));
        revised = charts(after, name -> result.includesSheet(name, false));
    }

    public static void compare(WorkbookComparisonResult result, XSSFWorkbook before, XSSFWorkbook after) throws IOException {
        WorkbookChartComparison comparison = new WorkbookChartComparison(result, before, after);
        comparison.match(chart -> Arrays.asList(chart.positionKey(), chart.fields), true);
        comparison.match(Chart::sheetTitleKey, false);
        comparison.match(chart -> chart.title, false);
        comparison.match(WorkbookChartComparison::definition, false);
        comparison.match(chart -> chart.seriesKey, false);
        comparison.match(Chart::positionKey, false);
        comparison.original.forEach(chart -> comparison.emit(chart, null, REMOVED_CHART, cell(chart, chart.fields.keySet()), null));
        comparison.revised.forEach(chart -> comparison.emit(null, chart, NEW_CHART, null, cell(chart, chart.fields.keySet())));
    }

    private static Set<Chart> charts(XSSFWorkbook workbook, Predicate<String> included) throws IOException {
        Set<Chart> result = new LinkedHashSet<>();
        for (int i = 0; i < workbook.getNumberOfSheets(); i++) {
            if (included.test(workbook.getSheetName(i))) {
                result.addAll(WorkbookChartReader.read(workbook.getSheetAt(i)));
            }
        }
        return result;
    }

    private static Map<String, String> definition(Chart chart) {
        Map<String, String> fields = new LinkedHashMap<>(chart.fields);
        fields.remove(PLACEMENT);
        return fields;
    }

    /** 不唯一的标题、数据来源或位置不作为配对依据，避免把相似图表误配。@author WangYunL */
    private void match(Function<Chart, ?> identity, boolean exact) {
        Map<Object, Deque<Chart>> before = index(original, identity);
        Map<Object, Deque<Chart>> after = index(revised, identity);
        before.forEach((key, left) -> {
            Deque<Chart> right = after.get(key);
            if (right == null) {
                return;
            }
            boolean unique = left.size() == 1 && right.size() == 1;
            if (exact || unique) {
                pair(left, right);
            }
        });
    }

    private static Map<Object, Deque<Chart>> index(Set<Chart> charts, Function<Chart, ?> identity) {
        Map<Object, Deque<Chart>> keys = new LinkedHashMap<>();
        for (Chart chart : charts) {
            Object value = identity.apply(chart);
            if (!"".equals(value)) {
                keys.computeIfAbsent(value, key -> new ArrayDeque<>()).addLast(chart);
            }
        }
        return keys;
    }

    private void pair(Deque<Chart> before, Deque<Chart> after) {
        while (!before.isEmpty() && !after.isEmpty()) {
            Chart left = before.removeFirst();
            Chart right = after.removeFirst();
            original.remove(left);
            revised.remove(right);
            Set<String> changed = new LinkedHashSet<>();
            left.fields.forEach((group, value) -> {
                if (!Objects.equals(value, right.fields.get(group))) {
                    changed.add(group);
                }
            });
            if (!changed.isEmpty()) {
                emit(left, right, "图表 · " + String.join("、", changed), cell(left, changed), cell(right, changed));
            }
        }
    }

    private static WorkbookComparisonCell cell(Chart chart, Set<String> groups) {
        StringJoiner description = new StringJoiner("\n");
        description.add("图表 · " + chart.name);
        for (String group : groups) {
            description.add(group + " · " + chart.fields.get(group));
        }
        return WorkbookComparisonCell.structure(description.toString());
    }

    private void emit(Chart before, Chart after, String label, WorkbookComparisonCell left, WorkbookComparisonCell right) {
        Chart chart = before == null ? after : before;
        WorkbookComparisonResult.RangeLocation range = new WorkbookComparisonResult.RangeLocation(
            address(before), address(after), before == null ? null : before.sheet, after == null ? null : after.sheet);
        result.addRange(result.sheetFor(chart.sheet, before != null), KIND, chart.name, label, left, right, range);
    }

    private static String address(Chart chart) {
        return chart == null || chart.range.isEmpty() ? null : chart.range;
    }
}
