package com.onlyoffice.workbook.comparison;

import com.onlyoffice.workbook.inspection.WorkbookExternalFormula;
import com.onlyoffice.workbook.inspection.WorkbookExternalSources;
import com.onlyoffice.workbook.inspection.WorkbookExternalSources.Source;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** 对照整本工作簿声明的外部数据来源，并保留其首个直接引用公式作为双侧定位点。@author WangYunL */
public final class WorkbookExternalLinkComparison {
    public static final String KIND = "external-workbook";
    private static final int ABSENT = -1;
    private static final int CAPACITY = 16;
    private final WorkbookComparisonResult result;
    private WorkbookComparisonResult.SheetPair scope;

    private WorkbookExternalLinkComparison(WorkbookComparisonResult result) {
        this.result = result;
    }

    static void compare(WorkbookComparisonResult result, XSSFWorkbook original, XSSFWorkbook revised) {
        WorkbookExternalSources before = WorkbookExternalSources.read(original);
        WorkbookExternalSources after = WorkbookExternalSources.read(revised);
        WorkbookExternalLinkComparison worker = new WorkbookExternalLinkComparison(result);
        if (!before.updatePolicy.equals(after.updatePolicy)) {
            result.add(worker.scope(), KIND, null, "外部数据更新方式",
                WorkbookComparisonCell.structure(before.policyLabel()), WorkbookComparisonCell.structure(after.policyLabel()));
        }
        if (!before.entries.isEmpty() || !after.entries.isEmpty()) {
            worker.compareSources(before, after, references(before, original), references(after, revised));
        }
    }

    private void compareSources(WorkbookExternalSources before, WorkbookExternalSources after, Usage[] oldUses, Usage[] newUses) {
        List<Source> left = before.entries;
        List<Source> right = after.entries;
        int[] pairs = new int[left.size()];
        Arrays.fill(pairs, ABSENT);
        boolean[] used = new boolean[right.size()];
        pair(left, right, pairs, used, Source::definition);
        pair(left, right, pairs, used, source -> Arrays.asList(source.type, source.target));
        pair(left, right, pairs, used, source -> source.slot);
        for (int i = 0; i < left.size(); i++) {
            int other = pairs[i];
            Source original = left.get(i);
            Source revised = other < 0 ? null : right.get(other);
            if (revised == null || !original.definition().equals(revised.definition())) {
                append(original, revised, oldUses[i], other < 0 ? null : newUses[other]);
            }
        }
        for (int i = 0; i < right.size(); i++) {
            if (!used[i]) {
                append(null, right.get(i), null, newUses[i]);
            }
        }
    }

    /** 优先匹配等价定义，其次按目标，最后以未匹配的原有编号核对重定向。@author WangYunL */
    private static void pair(List<Source> left, List<Source> right, int[] pairs, boolean[] used, Function<Source, ?> key) {
        Map<Object, Deque<Integer>> candidates = new HashMap<>(CAPACITY);
        for (int i = 0; i < right.size(); i++) {
            if (!used[i]) {
                candidates.computeIfAbsent(key.apply(right.get(i)), value -> new ArrayDeque<>()).add(i);
            }
        }
        for (int i = 0; i < left.size(); i++) {
            if (pairs[i] >= 0) {
                continue;
            }
            Deque<Integer> matching = candidates.get(key.apply(left.get(i)));
            if (matching != null && !matching.isEmpty()) {
                int other = matching.removeFirst();
                pairs[i] = other;
                used[other] = true;
            }
        }
    }

    private void append(Source original, Source revised, Usage previous, Usage current) {
        String name = original == null ? revised.sourceLabel() : original.sourceLabel();
        String label;
        if (original == null) {
            label = "新增外部来源";
        } else if (revised == null) {
            label = "删除外部来源";
        } else {
            label = original.target.equals(revised.target) ? "外部来源设置变更" : "外部来源目标变更";
        }
        WorkbookComparisonResult.RangeLocation position = new WorkbookComparisonResult.RangeLocation(
            previous == null ? null : previous.address, current == null ? null : current.address,
            previous == null ? null : previous.sheet, current == null ? null : current.sheet);
        result.addRange(scope(), KIND, WorkbookExternalSources.excerpt(name), label, cell(original, previous), cell(revised, current), position);
    }

    private static WorkbookComparisonCell cell(Source source, Usage usage) {
        return source == null ? null : WorkbookComparisonCell.structure(source.describe(usage == null ? 0 : usage.count));
    }

    private WorkbookComparisonResult.SheetPair scope() {
        if (scope == null) {
            scope = result.sheets.stream().filter(pair -> pair.workbookScope).findFirst().orElseGet(result::workbookGroup);
        }
        return scope;
    }

    private static Usage[] references(WorkbookExternalSources definitions, XSSFWorkbook workbook) {
        Usage[] collected = new Usage[definitions.entries.size()];
        if (collected.length == 0) {
            return collected;
        }
        for (int index = 0; index < workbook.getNumberOfSheets(); index++) {
            XSSFSheet tab = workbook.getSheetAt(index);
            for (Row row : tab) {
                for (Cell cell : row) {
                    XSSFCell sheetCell = (XSSFCell) cell;
                    if (sheetCell.getCellType() == CellType.FORMULA) {
                        recordFormula(collected, sheetCell, tab.getSheetName());
                    }
                }
            }
        }
        return collected;
    }

    private static void recordFormula(Usage[] collected, XSSFCell cell, String sheet) {
        for (int slot : WorkbookExternalFormula.references(cell.getCellFormula())) {
            int index = slot - 1;
            if (index < collected.length) {
                if (collected[index] == null) {
                    collected[index] = new Usage(sheet, cell.getAddress().formatAsString());
                }
                collected[index].count++;
            }
        }
    }

    /** 同一公式重复引用同一编号计为一个公式，首处坐标按原工作簿顺序记录。@author WangYunL */
    private static final class Usage {
        final String sheet;
        final String address;
        int count;

        Usage(String sheet, String address) {
            this.sheet = sheet;
            this.address = address;
        }
    }
}
