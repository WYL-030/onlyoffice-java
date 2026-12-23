package com.onlyoffice.workbook.comparison;

import com.onlyoffice.workbook.inspection.WorkbookNameReference;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTDefinedName;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTDefinedNames;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.StringJoiner;

import static com.onlyoffice.workbook.xml.WorkbookRuleXml.normalizeFormula;

/** 按名称和作用域核对工作簿定义，保留两侧真实引用与定位工作表。@author WangYunL */
final class WorkbookDefinedNameComparison {
    static final String KIND = "defined-name";
    private static final String ADDED = "新增名称";
    private static final String REMOVED = "删除名称";
    private static final String SPELLING = "名称写法";
    private static final String SCOPE = "作用域";
    private static final String FORMULA = "引用或公式";
    private static final String HIDDEN = "隐藏状态";
    private static final String COMMENT = "备注";
    private static final String FLAGS = "名称属性";
    private final WorkbookComparisonResult result;
    private WorkbookComparisonResult.SheetPair workbookGroup;

    private WorkbookDefinedNameComparison(WorkbookComparisonResult result) {
        this.result = result;
    }

    static void compare(WorkbookComparisonResult result, XSSFWorkbook original, XSSFWorkbook revised) {
        WorkbookDefinedNameComparison comparison = new WorkbookDefinedNameComparison(result);
        comparison.compareDefinitions(index(original, result, true), index(revised, result, false));
    }

    private static Map<String, Name> index(XSSFWorkbook workbook, WorkbookComparisonResult result, boolean original) {
        Map<String, Name> definitions = new LinkedHashMap<>();
        CTDefinedNames source = workbook.getCTWorkbook().getDefinedNames();
        if (source == null) {
            return definitions;
        }
        for (CTDefinedName item : source.getDefinedNameList()) {
            String title = item.getName();
            if (title == null || title.isEmpty()) {
                continue;
            }
            long index = item.isSetLocalSheetId() ? item.getLocalSheetId() : -1;
            if (index >= workbook.getNumberOfSheets()) {
                continue;
            }
            String scope = index < 0 ? null : workbook.getSheetName((int) index);
            if (!result.includesSheet(scope, original)) {
                continue;
            }
            Name name = new Name(workbook, title, scope, item);
            definitions.putIfAbsent(name.scopeKey + "\0" + name.key, name);
        }
        return definitions;
    }

    private void compareDefinitions(Map<String, Name> original, Map<String, Name> revised) {
        Iterator<Map.Entry<String, Name>> iterator = original.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<String, Name> entry = iterator.next();
            Name after = revised.remove(entry.getKey());
            if (after != null) {
                emit(entry.getValue(), after);
                iterator.remove();
            }
        }
        Map<String, List<String>> beforeKeys = unmatchedScopes(original);
        Map<String, List<String>> afterKeys = unmatchedScopes(revised);
        beforeKeys.forEach((name, before) -> {
            List<String> after = afterKeys.get(name);
            boolean unique = after != null && before.size() == 1 && after.size() == 1;
            if (unique) {
                emit(original.remove(before.get(0)), revised.remove(after.get(0)));
            }
        });
        original.values().forEach(name -> add(name, null, REMOVED));
        revised.values().forEach(name -> add(null, name, ADDED));
    }

    private static Map<String, List<String>> unmatchedScopes(Map<String, Name> definitions) {
        Map<String, List<String>> result = new LinkedHashMap<>();
        definitions.forEach((key, name) -> result.computeIfAbsent(name.key, item -> new ArrayList<>()).add(key));
        return result;
    }

    private void emit(Name before, Name after) {
        StringJoiner changes = new StringJoiner("、");
        if (!before.name.equals(after.name)) {
            changes.add(SPELLING);
        }
        if (!before.scopeKey.equals(after.scopeKey)) {
            changes.add(SCOPE);
        }
        if (!before.formula.equals(after.formula)) {
            changes.add(FORMULA);
        }
        if (before.hidden != after.hidden) {
            changes.add(HIDDEN);
        }
        if (!before.comment.equals(after.comment)) {
            changes.add(COMMENT);
        }
        if (!before.flags.equals(after.flags)) {
            changes.add(FLAGS);
        }
        if (changes.length() > 0) {
            add(before, after, "名称定义 · " + changes);
        }
    }

    private void add(Name before, Name after, String label) {
        Name name = before == null ? after : before;
        WorkbookComparisonResult.SheetPair group = group(name, after, before != null);
        String leftSheet = targetSheet(before);
        String rightSheet = targetSheet(after);
        boolean leftIncluded = result.includesSheet(leftSheet, true);
        boolean rightIncluded = result.includesSheet(rightSheet, false);
        WorkbookComparisonResult.RangeLocation range = new WorkbookComparisonResult.RangeLocation(
            leftIncluded ? address(before) : null, rightIncluded ? address(after) : null,
            leftIncluded ? leftSheet : null, rightIncluded ? rightSheet : null);
        result.addRange(group, KIND, name.name, label, cell(before), cell(after), range);
    }

    private WorkbookComparisonResult.SheetPair group(Name name, Name after, boolean original) {
        boolean differentScopes = after != null && !name.scopeKey.equals(after.scopeKey);
        boolean localGroup = !differentScopes || result.selectedSheetsOnly;
        if (name.scope != null && localGroup) {
            return result.sheetFor(name.scope, original);
        }
        if (workbookGroup == null) {
            workbookGroup = result.workbookGroup();
        }
        return workbookGroup;
    }

    private static String targetSheet(Name name) {
        if (name == null) {
            return null;
        }
        return name.reference == null ? name.scope : name.reference.sheet;
    }

    private static String address(Name name) {
        return name == null || name.reference == null ? null : name.reference.address;
    }

    private static WorkbookComparisonCell cell(Name name) {
        if (name == null) {
            return null;
        }
        StringJoiner details = new StringJoiner("\n");
        details.add("名称 · " + name.name)
            .add("作用域 · " + (name.scope == null ? "整个工作簿" : name.scope))
            .add("引用或公式 · " + (name.formula.isEmpty() ? "空" : name.formula))
            .add("名称可见性 · " + (name.hidden ? "隐藏" : "可见"));
        if (!name.comment.isEmpty()) {
            details.add("备注 · " + name.comment);
        }
        if (!name.flags.isEmpty()) {
            details.add("属性 · " + name.flags);
        }
        return WorkbookComparisonCell.structure(details.toString());
    }

    private static String flags(CTDefinedName item) {
        StringJoiner values = new StringJoiner("、");
        if (item.getFunction()) {
            values.add("函数");
        }
        if (item.getWorkbookParameter()) {
            values.add("工作簿参数");
        }
        if (item.getPublishToServer()) {
            values.add("发布到服务器");
        }
        if (item.getVbProcedure()) {
            values.add("VBA 过程");
        }
        if (item.getXlm()) {
            values.add("旧式宏");
        }
        return values.toString();
    }

    /** 名称标识、文本定义和可导航位置分别保存，公式始终作为文本读取。@author WangYunL */
    private static final class Name {
        final String key;
        final String name;
        final String scope;
        final String scopeKey;
        final String formula;
        final boolean hidden;
        final String comment;
        final String flags;
        final WorkbookNameReference reference;

        Name(XSSFWorkbook workbook, String name, String scope, CTDefinedName source) {
            key = name.toLowerCase(Locale.ROOT);
            this.name = name;
            this.scope = scope;
            scopeKey = scope == null ? "" : scope.toLowerCase(Locale.ROOT);
            formula = normalizeFormula(Objects.toString(source.getStringValue(), ""));
            hidden = source.getHidden();
            comment = Objects.toString(source.getComment(), "");
            flags = flags(source);
            reference = WorkbookNameReference.first(workbook, scope, formula);
        }
    }
}
