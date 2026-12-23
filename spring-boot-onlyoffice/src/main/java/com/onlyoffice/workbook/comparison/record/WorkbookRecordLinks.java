package com.onlyoffice.workbook.comparison.record;

import com.onlyoffice.workbook.comparison.WorkbookComparisonResult;
import com.onlyoffice.workbook.comparison.WorkbookHyperlinkComparison;
import com.onlyoffice.workbook.inspection.WorkbookHyperlinkReader;
import com.onlyoffice.workbook.inspection.WorkbookHyperlinkReader.Definition;

import org.apache.poi.ss.util.CellAddress;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.TreeMap;

/** 将所在行和列范围映射到记录字段，让相同链接随记录移动。@author WangYunL */
final class WorkbookRecordLinks {
    private final SheetLinks left;
    private final SheetLinks right;

    WorkbookRecordLinks(WorkbookRecordTable left, WorkbookRecordTable right, WorkbookRecordOptions options) {
        this.left = new SheetLinks(left, options);
        this.right = new SheetLinks(right, options);
    }

    void compare(WorkbookComparisonResult result, WorkbookComparisonResult.SheetPair pair,
                 WorkbookRecordTable.Entry before, WorkbookRecordTable.Entry after) {
        Map<String, Definition> oldFields = left.at(before);
        Map<String, Definition> newFields = right.at(after);
        if (oldFields.isEmpty() && newFields.isEmpty()) {
            return;
        }
        Set<String> fields = new LinkedHashSet<>(oldFields.keySet());
        fields.addAll(newFields.keySet());
        String key = before == null ? after.key : before.key;
        for (String field : fields) {
            Definition original = oldFields.get(field);
            Definition revised = newFields.get(field);
            if (original != null && revised != null && original.properties.equals(revised.properties)) {
                continue;
            }
            WorkbookComparisonResult.RecordLocation location = new WorkbookComparisonResult.RecordLocation(key, field,
                left.address(before, field), right.address(after, field));
            result.addRecord(pair, WorkbookHyperlinkComparison.KIND, WorkbookHyperlinkComparison.label(original, revised),
                WorkbookHyperlinkComparison.cell(original), WorkbookHyperlinkComparison.cell(revised), location);
        }
    }

    /** 区间树按起始行组织，按子树结束行剪枝，仅投影至当前记录的具名列。@author WangYunL */
    private static final class SheetLinks {
        private final Map<String, Integer> columns;
        private final NavigableMap<Integer, String> fieldsByColumn = new TreeMap<>();
        private final LinkSpan spans;

        SheetLinks(WorkbookRecordTable table, WorkbookRecordOptions options) {
            columns = table.columns;
            columns.forEach((field, column) -> {
                if (options.includesField(field)) {
                    fieldsByColumn.put(column, field);
                }
            });
            List<Definition> links = new ArrayList<>(WorkbookHyperlinkReader.read(table.sheet).values());
            links.sort(Comparator.comparingInt(link -> link.range.getFirstRow()));
            spans = LinkSpan.build(links, 0, links.size());
        }

        Map<String, Definition> at(WorkbookRecordTable.Entry entry) {
            if (entry == null || spans == null) {
                return Collections.emptyMap();
            }
            Map<String, Definition> fields = new LinkedHashMap<>();
            collect(spans, entry.row - 1, fields);
            return fields;
        }

        private void collect(LinkSpan span, int row, Map<String, Definition> fields) {
            if (span == null || span.lastRow < row) {
                return;
            }
            Definition link = span.link;
            if (link.range.getFirstRow() <= row) {
                collect(span.after, row, fields);
                if (link.range.getLastRow() >= row) {
                    fieldsByColumn.subMap(link.range.getFirstColumn(), true, link.range.getLastColumn(), true)
                        .values().forEach(field -> fields.putIfAbsent(field, link));
                }
            }
            collect(span.before, row, fields);
        }

        String address(WorkbookRecordTable.Entry entry, String field) {
            Integer column = columns.get(field);
            return entry == null || column == null ? null : new CellAddress(entry.row - 1, column).formatAsString();
        }
    }

    /** 节点只保留保存过的范围及子树行边界，链接覆盖的空行不会生成记录。@author WangYunL */
    private static final class LinkSpan {
        final Definition link;
        final LinkSpan before;
        final LinkSpan after;
        final int lastRow;

        private LinkSpan(Definition link, LinkSpan before, LinkSpan after) {
            this.link = link;
            this.before = before;
            this.after = after;
            lastRow = Math.max(link.range.getLastRow(), Math.max(end(before), end(after)));
        }

        static LinkSpan build(List<Definition> links, int from, int until) {
            if (from == until) {
                return null;
            }
            int middle = (from + until) >>> 1;
            return new LinkSpan(links.get(middle), build(links, from, middle), build(links, middle + 1, until));
        }

        private static int end(LinkSpan span) {
            return span == null ? -1 : span.lastRow;
        }
    }
}
