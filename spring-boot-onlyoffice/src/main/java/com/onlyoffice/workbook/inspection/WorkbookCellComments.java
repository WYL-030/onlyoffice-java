package com.onlyoffice.workbook.inspection;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.onlyoffice.workbook.comparison.WorkbookComparisonCell;
import com.onlyoffice.workbook.comparison.WorkbookTableFilters;

import org.apache.poi.ss.util.CellAddress;
import org.apache.poi.ss.util.CellRangeAddress;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 保存单元格备注和讨论的可读快照，结构化键用于比较作者、内容及回复。@author WangYunL */
public final class WorkbookCellComments {
    public static final String KIND = "comment";
    private static final String NOTE = "备注";
    private static final String DISCUSSION = "讨论批注";
    private static final int HEX = 16;
    private static final Pattern ESCAPE = Pattern.compile("_x([0-9a-f]{4})_", Pattern.CASE_INSENSITIVE);
    /** 按单元格地址归组的批注，仅供内部处理，不写入 JSON。@author WangYunL 2026-12-23 */
    @JsonIgnore
    public final Map<CellAddress, Group> cells = new TreeMap<>();

    static CellAddress address(String reference) {
        CellRangeAddress range = WorkbookTableFilters.range(reference.trim());
        if (range == null || range.getFirstRow() != range.getLastRow() || range.getFirstColumn() != range.getLastColumn()) {
            return null;
        }
        return new CellAddress(range.getFirstRow(), range.getFirstColumn());
    }

    void note(CellAddress address, String author, String body) {
        Group target = cells.computeIfAbsent(address, key -> new Group());
        target.notes.add(new Entry(Arrays.asList(author, body), "备注 · " + author + "\n" + body, null,
            new Activity(author, "", null)));
    }

    void discussion(CellAddress address, List<String> signature, String text, boolean resolved, Activity activity) {
        Group target = cells.computeIfAbsent(address, key -> new Group());
        target.discussions.add(new Entry(signature, text, resolved, activity));
    }

    public static Difference difference(Group before, Group after) {
        boolean notesChanged = !signature(before, true).equals(signature(after, true));
        boolean discussionsChanged = !signature(before, false).equals(signature(after, false));
        if (!notesChanged && !discussionsChanged) {
            return null;
        }
        String type = notesChanged && discussionsChanged ? "备注与讨论批注" : notesChanged ? NOTE : DISCUSSION;
        String label = before == null ? "新增" + type : after == null ? "删除" + type : type + "变更";
        return new Difference(label, cell(before), cell(after));
    }

    private static List<List<String>> signature(Group group, boolean notes) {
        if (group == null) {
            return Collections.emptyList();
        }
        List<List<String>> result = new ArrayList<>();
        for (Entry entry : notes ? group.notes : group.discussions) {
            result.add(entry.signature);
        }
        return result;
    }

    private static WorkbookComparisonCell cell(Group group) {
        if (group == null) {
            return null;
        }
        StringJoiner text = new StringJoiner("\n\n");
        group.notes.forEach(entry -> text.add(entry.text));
        group.discussions.forEach(entry -> text.add(entry.text));
        return WorkbookComparisonCell.structure(text.toString());
    }

    /** 一次解码 Excel 字符转义，保留通过转义下划线写入的普通文字。@author WangYunL */
    static String normalize(String value) {
        Matcher matcher = ESCAPE.matcher(value);
        StringBuffer decoded = new StringBuffer();
        while (matcher.find()) {
            char symbol = (char) Integer.parseInt(matcher.group(1), HEX);
            matcher.appendReplacement(decoded, Matcher.quoteReplacement(String.valueOf(symbol)));
        }
        matcher.appendTail(decoded);
        return decoded.toString().replace("\r\n", "\n").replace('\r', '\n');
    }

    /** 同一单元格的普通备注和讨论独立保存。@author WangYunL */
    public static final class Group {
        final List<Entry> notes = new ArrayList<>();
        final List<Entry> discussions = new ArrayList<>();
    }

    /** 比较键和展示文本独立，正文中的换行不改变字段归属。@author WangYunL */
    static final class Entry {
        final List<String> signature;
        final String text;
        final Boolean resolved;
        final Activity activity;

        Entry(List<String> signature, String text, Boolean resolved, Activity activity) {
            this.signature = signature;
            this.text = text;
            this.resolved = resolved;
            this.activity = activity;
        }
    }

    /** 清单活动信息独立于现有比较签名和展示正文。@author WangYunL */
    static final class Activity {
        final String author;
        final String latest;
        final Integer replies;

        Activity(String author, String latest, Integer replies) {
            this.author = author;
            this.latest = latest;
            this.replies = replies;
        }
    }

    /** 单元格批注差异同时用于地址对照及按编号匹配。@author WangYunL */
    public static final class Difference {
        @JsonIgnore
        public final String label;
        @JsonIgnore
        public final WorkbookComparisonCell before;
        @JsonIgnore
        public final WorkbookComparisonCell after;

        Difference(String label, WorkbookComparisonCell before, WorkbookComparisonCell after) {
            this.label = label;
            this.before = before;
            this.after = after;
        }
    }
}
