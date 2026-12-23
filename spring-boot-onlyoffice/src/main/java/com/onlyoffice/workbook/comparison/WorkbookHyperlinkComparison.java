package com.onlyoffice.workbook.comparison;

import com.onlyoffice.workbook.inspection.WorkbookHyperlinkReader;
import com.onlyoffice.workbook.inspection.WorkbookHyperlinkReader.Definition;

import org.apache.poi.xssf.usermodel.XSSFSheet;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/** 在同名工作表中先比较原地址，再匹配两侧唯一的同内容移动链接。@author WangYunL */
public final class WorkbookHyperlinkComparison {
    public static final String KIND = "hyperlink";
    private static final int UNIQUE = 1;
    private static final int INITIAL_CAPACITY = 16;

    private WorkbookHyperlinkComparison() {
    }

    static void compare(WorkbookComparisonResult result, WorkbookComparisonResult.SheetPair pair,
                        XSSFSheet before, XSSFSheet after) {
        Map<String, Definition> left = WorkbookHyperlinkReader.read(before);
        Map<String, Definition> right = new LinkedHashMap<>(WorkbookHyperlinkReader.read(after));
        Map<Map<String, String>, Integer> oldCounts = countUnmatched(left, right);
        Map<Map<String, String>, String> candidates = new HashMap<>(INITIAL_CAPACITY);
        Map<Map<String, String>, Integer> newCounts = countUnmatched(right, left);
        right.forEach((address, link) -> {
            if (!left.containsKey(address) && newCounts.get(link.properties) == UNIQUE) {
                candidates.put(link.properties, address);
            }
        });
        left.forEach((address, link) -> {
            Definition match = right.remove(address);
            if (match != null) {
                if (!link.properties.equals(match.properties)) {
                    append(result, pair, "超链接属性变更", link, match);
                }
                return;
            }
            if (oldCounts.get(link.properties) == UNIQUE) {
                match = right.remove(candidates.get(link.properties));
            }
            append(result, pair, match == null ? "删除超链接" : "超链接范围变更", link, match);
        });
        right.values().forEach(link -> append(result, pair, "新增超链接", null, link));
    }

    private static Map<Map<String, String>, Integer> countUnmatched(Map<String, Definition> links, Map<String, Definition> other) {
        Map<Map<String, String>, Integer> counts = new HashMap<>(INITIAL_CAPACITY);
        links.forEach((address, link) -> {
            if (!other.containsKey(address)) {
                counts.merge(link.properties, UNIQUE, Integer::sum);
            }
        });
        return counts;
    }

    public static String label(Definition before, Definition after) {
        if (before == null) {
            return "新增超链接";
        }
        return after == null ? "删除超链接" : "超链接属性变更";
    }

    public static WorkbookComparisonCell cell(Definition link) {
        return link == null ? null : link.cell();
    }

    private static String address(Definition link) {
        return link == null ? null : link.range.formatAsString();
    }

    private static void append(WorkbookComparisonResult result, WorkbookComparisonResult.SheetPair pair, String label,
                               Definition before, Definition after) {
        String original = address(before);
        String revised = address(after);
        WorkbookComparisonResult.RangeLocation location = new WorkbookComparisonResult.RangeLocation(original, revised);
        result.addRange(pair, KIND, original == null ? revised : original, label, cell(before), cell(after), location);
    }
}
