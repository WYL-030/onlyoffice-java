package com.onlyoffice.workbook.inspection.validation;

import com.onlyoffice.workbook.comparison.WorkbookComparisonCell;
import com.onlyoffice.workbook.comparison.WorkbookComparisonResult;
import com.onlyoffice.workbook.inspection.validation.WorkbookDataValidationReader.Rule;

import org.apache.poi.xssf.usermodel.XSSFSheet;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 比较已保存的规则定义，先匹配相同范围，再匹配可以唯一定位的范围调整。@author WangYunL */
public final class WorkbookDataValidationComparison {
    static final String KIND = "validation";
    private static final String SETTINGS = "数据验证设置变更";
    private static final String RANGE = "适用范围或公式基准变更";
    private static final String ADDED = "新增数据验证";
    private static final String REMOVED = "删除数据验证";
    private final WorkbookComparisonResult result;
    private final WorkbookComparisonResult.SheetPair sheet;

    private WorkbookDataValidationComparison(WorkbookComparisonResult result, WorkbookComparisonResult.SheetPair sheet) {
        this.result = result;
        this.sheet = sheet;
    }

    public static void compare(WorkbookComparisonResult result, WorkbookComparisonResult.SheetPair sheet, XSSFSheet before, XSSFSheet after) {
        WorkbookDataValidationReader oldSettings = WorkbookDataValidationReader.read(before);
        WorkbookDataValidationReader newSettings = WorkbookDataValidationReader.read(after);
        WorkbookDataValidationComparison comparison = new WorkbookDataValidationComparison(result, sheet);
        comparison.compareRules(index(oldSettings.rules), index(newSettings.rules));
        if (oldSettings.promptsDisabled != newSettings.promptsDisabled) {
            result.add(sheet, KIND, null, "工作表输入提示", prompt(oldSettings), prompt(newSettings));
        }
    }

    private static WorkbookComparisonCell prompt(WorkbookDataValidationReader sheet) {
        return WorkbookComparisonCell.structure(sheet.promptsDisabled ? "全表禁用提示" : "按各规则提示设置");
    }

    /** 规则可能同时写入普通和扩展区，同范围同设置的重复声明合并。@author WangYunL */
    private static Map<List<String>, Map<List<String>, Rule>> index(List<Rule> rules) {
        Map<List<String>, Map<List<String>, Rule>> scopes = new LinkedHashMap<>();
        for (Rule rule : rules) {
            scopes.computeIfAbsent(rule.scope, key -> new LinkedHashMap<>()).putIfAbsent(rule.fingerprint, rule);
        }
        return scopes;
    }

    private void compareRules(Map<List<String>, Map<List<String>, Rule>> left, Map<List<String>, Map<List<String>, Rule>> right) {
        left.forEach((scope, before) -> sameScope(before, right.get(scope)));
        Map<List<String>, List<Rule>> oldSettings = bySettings(left);
        Map<List<String>, List<Rule>> newSettings = bySettings(right);
        oldSettings.forEach((settings, before) -> {
            List<Rule> after = newSettings.get(settings);
            if (before.size() == 1 && after != null && after.size() == 1) {
                Rule oldRule = before.get(0);
                Rule newRule = after.get(0);
                emit(RANGE, oldRule, newRule);
                left.get(oldRule.scope).remove(oldRule.fingerprint);
                right.get(newRule.scope).remove(newRule.fingerprint);
            }
        });
        left.values().forEach(rules -> rules.values().forEach(rule -> emit(REMOVED, rule, null)));
        right.values().forEach(rules -> rules.values().forEach(rule -> emit(ADDED, null, rule)));
    }

    private void sameScope(Map<List<String>, Rule> before, Map<List<String>, Rule> after) {
        if (after == null) {
            return;
        }
        before.keySet().removeIf(settings -> after.remove(settings) != null);
        if (before.size() == 1 && after.size() == 1) {
            Rule oldRule = before.values().iterator().next();
            Rule newRule = after.values().iterator().next();
            emit(oldRule.settings.equals(newRule.settings) ? RANGE : SETTINGS, oldRule, newRule);
            before.clear();
            after.clear();
        }
    }

    private static Map<List<String>, List<Rule>> bySettings(Map<List<String>, Map<List<String>, Rule>> scopes) {
        Map<List<String>, List<Rule>> grouped = new LinkedHashMap<>();
        scopes.values().forEach(rules -> rules.values().forEach(rule ->
            grouped.computeIfAbsent(rule.settings, key -> new ArrayList<>()).add(rule)));
        return grouped;
    }

    private void emit(String label, Rule before, Rule after) {
        WorkbookComparisonResult.RangeLocation range = new WorkbookComparisonResult.RangeLocation(
            before == null ? null : before.address, after == null ? null : after.address);
        result.addRange(sheet, KIND, label, before == null ? null : before.cell(), after == null ? null : after.cell(), range);
    }
}
