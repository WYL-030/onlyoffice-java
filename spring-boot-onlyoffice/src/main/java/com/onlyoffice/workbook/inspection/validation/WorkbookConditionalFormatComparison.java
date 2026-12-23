package com.onlyoffice.workbook.inspection.validation;

import com.onlyoffice.workbook.comparison.WorkbookComparisonResult;
import com.onlyoffice.workbook.inspection.validation.WorkbookConditionalFormatReader.Rule;

import org.apache.poi.xssf.usermodel.XSSFSheet;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;
import java.util.function.Function;

/** 比较条件格式的设置、适用范围及两侧共有规则的执行顺序。@author WangYunL */
public final class WorkbookConditionalFormatComparison {
    static final String KIND = "conditional-formatting";
    private static final String NEW_RULE = "新增条件格式";
    private static final String REMOVED_RULE = "删除条件格式";
    private static final String SETTINGS = "规则设置";
    private static final String RANGE = "适用范围";
    private static final String ANCHOR = "公式基准";
    private static final String ORDER = "优先级顺序";
    private final Set<Rule> original;
    private final Set<Rule> revised;
    private final List<Pair> matches = new ArrayList<>();

    private WorkbookConditionalFormatComparison(List<Rule> before, List<Rule> after) {
        original = new LinkedHashSet<>(before);
        revised = new LinkedHashSet<>(after);
    }

    public static void compare(WorkbookComparisonResult result, WorkbookComparisonResult.SheetPair sheet, XSSFSheet before, XSSFSheet after) {
        WorkbookConditionalFormatComparison comparison =
            new WorkbookConditionalFormatComparison(WorkbookConditionalFormatReader.read(before), WorkbookConditionalFormatReader.read(after));
        comparison.match(rule -> Arrays.asList(rule.scope, rule.settings, rule.anchor), true);
        comparison.match(rule -> rule.settings, false);
        comparison.match(rule -> Arrays.asList(rule.scope, rule.type), false);
        comparison.match(rule -> rule.scope, false);
        comparison.emit(result, sheet);
    }

    private void match(Function<Rule, List<?>> key, boolean identical) {
        Map<List<?>, Deque<Rule>> left = index(original, key);
        Map<List<?>, Deque<Rule>> right = index(revised, key);
        left.forEach((signature, before) -> {
            Deque<Rule> after = right.get(signature);
            if (after == null) {
                return;
            }
            boolean unique = before.size() == 1 && after.size() == 1;
            if (identical || unique) {
                pair(before, after);
            }
        });
    }

    private void pair(Deque<Rule> before, Deque<Rule> after) {
        while (!before.isEmpty() && !after.isEmpty()) {
            Rule left = before.removeFirst();
            Rule right = after.removeFirst();
            matches.add(new Pair(left, right));
            original.remove(left);
            revised.remove(right);
        }
    }

    private static Map<List<?>, Deque<Rule>> index(Set<Rule> rules, Function<Rule, List<?>> key) {
        Map<List<?>, Deque<Rule>> indexed = new LinkedHashMap<>();
        for (Rule rule : rules) {
            indexed.computeIfAbsent(key.apply(rule), value -> new ArrayDeque<>()).addLast(rule);
        }
        return indexed;
    }

    /** 新增或删除规则可能重编序号，以实际配对的规则判断执行次序变化。@author WangYunL */
    private void emit(WorkbookComparisonResult result, WorkbookComparisonResult.SheetPair sheet) {
        matches.sort(Comparator.comparingInt(pair -> pair.original.position));
        List<Pair> newOrder = new ArrayList<>(matches);
        newOrder.sort(Comparator.comparingInt(pair -> pair.revised.position));
        for (int i = 0; i < matches.size(); i++) {
            Pair pair = matches.get(i);
            String label = pair.change(i, newOrder);
            if (label != null) {
                add(result, sheet, label, pair.original, pair.revised);
            }
        }
        original.forEach(rule -> add(result, sheet, REMOVED_RULE, rule, null));
        revised.forEach(rule -> add(result, sheet, NEW_RULE, null, rule));
    }

    private static void add(WorkbookComparisonResult result, WorkbookComparisonResult.SheetPair sheet,
                            String label, Rule before, Rule after) {
        WorkbookComparisonResult.RangeLocation range = new WorkbookComparisonResult.RangeLocation(
            before == null ? null : before.address, after == null ? null : after.address);
        result.addRange(sheet, KIND, label, before == null ? null : before.cell(), after == null ? null : after.cell(), range);
    }

    /** 同一对规则的设置、范围及次序变化汇总为一条明细。@author WangYunL */
    private static final class Pair {
        final Rule original;
        final Rule revised;

        Pair(Rule original, Rule revised) {
            this.original = original;
            this.revised = revised;
        }

        String change(int index, List<Pair> newOrder) {
            StringJoiner groups = new StringJoiner("、");
            if (!original.settings.equals(revised.settings)) {
                groups.add(SETTINGS);
            }
            if (!original.scope.equals(revised.scope)) {
                groups.add(RANGE);
            } else if (changedFormulaAnchor()) {
                groups.add(ANCHOR);
            }
            if (newOrder.get(index) != this) {
                groups.add(ORDER);
            }
            return groups.length() == 0 ? null : "条件格式 · " + groups;
        }

        private boolean changedFormulaAnchor() {
            boolean bothReferenceCells = !original.anchor.isEmpty() && !revised.anchor.isEmpty();
            return bothReferenceCells && !original.anchor.equals(revised.anchor);
        }
    }
}
