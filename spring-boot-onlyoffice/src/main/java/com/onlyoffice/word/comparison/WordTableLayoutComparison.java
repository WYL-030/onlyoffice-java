package com.onlyoffice.word.comparison;

import com.onlyoffice.word.comparison.WordStructureLayout.Cell;
import com.onlyoffice.word.comparison.WordStructureLayout.Row;
import com.onlyoffice.word.comparison.WordStructureLayout.Table;
import com.onlyoffice.word.xml.WordFormattingValues;

import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.List;

/** 在已经匹配的表格、行和单元格之间比较版式，复用原有网格预览。@author WangYunL */
final class WordTableLayoutComparison {
    private WordTableLayoutComparison() {
    }

    static GridWidths table(Table original, Table revised, List<WordStructureDiff.Change> result) {
        WordFormattingValues.Delta delta = WordTableLayoutProperties.between(
            WordTableLayoutProperties.table(original.element), WordTableLayoutProperties.table(revised.element));
        if (delta != null) {
            add(result, tableLabel(original) + "版式", original.first, revised.first, delta, ComparisonTableDetail.columns(original, revised));
        }
        List<String> a = WordTableLayoutProperties.columns(original.element);
        List<String> b = WordTableLayoutProperties.columns(revised.element);
        boolean changed = columns(original, revised, a, b, result);
        return new GridWidths(a, b, changed);
    }

    /** 网格列数一致时才按列序对照列宽，增删列继续由结构差异呈现。@author WangYunL */
    private static boolean columns(Table original, Table revised, List<String> a, List<String> b, List<WordStructureDiff.Change> result) {
        if (original.columns() != revised.columns() || a.equals(b)) {
            return false;
        }
        boolean changed = false;
        int count = Math.min(a.size(), b.size());
        int[] oldParagraphs = columnParagraphs(original, count);
        int[] newParagraphs = columnParagraphs(revised, count);
        for (int i = 0; i < count; i++) {
            if (!a.get(i).equals(b.get(i))) {
                changed = true;
                WordFormattingValues.Delta delta = new WordFormattingValues.Delta("网格列宽 " + a.get(i), "网格列宽 " + b.get(i));
                add(result, tableLabel(original) + "第 " + (i + 1) + " 列宽度", oldParagraphs[i],
                    newParagraphs[i], delta, ComparisonTableDetail.columnLayout(original, revised, i));
            }
        }
        return changed;
    }

    static void row(Row original, Row revised, List<WordStructureDiff.Change> result) {
        WordFormattingValues.Delta delta = WordTableLayoutProperties.between(
            WordTableLayoutProperties.row(original.element), WordTableLayoutProperties.row(revised.element));
        if (delta != null) {
            ComparisonTableDetail detail = ComparisonTableDetail.rows(original.table, revised.table,
                Collections.singleton(original.index), Collections.singleton(revised.index), original.index, revised.index);
            add(result, tableLabel(original.table) + "第 " + (original.index + 1) + " 行版式", original.first(), revised.first(), delta, detail);
        }
    }

    static void cell(Cell original, Cell revised, GridWidths widths, List<WordStructureDiff.Change> result) {
        boolean cellWidth = widths.includeCellWidth(original, revised);
        WordFormattingValues.Delta delta = WordTableLayoutProperties.between(WordTableLayoutProperties.cell(original.element, cellWidth),
            WordTableLayoutProperties.cell(revised.element, cellWidth));
        if (delta != null) {
            String label = tableLabel(original.table) + "第 " + (original.row.index + 1) + " 行第 " + (original.start + 1) + " 列版式";
            add(result, label, original.first(), revised.first(), delta, ComparisonTableDetail.merge(original.row, revised.row, original, revised));
        }
    }

    /** 一次遍历收集各列的首个段落，跨列单元格内只访问尚未找到锚点的列。@author WangYunL */
    private static int[] columnParagraphs(Table table, int columns) {
        int[] paragraphs = new int[columns];
        Arrays.fill(paragraphs, table.first);
        BitSet missing = new BitSet(columns);
        missing.set(0, columns);
        for (Row row : table.rows) {
            for (Cell cell : row.cells) {
                if (cell.paragraphs.isEmpty()) {
                    continue;
                }
                int end = cell.start + cell.span;
                for (int i = missing.nextSetBit(cell.start); i >= 0 && i < end; i = missing.nextSetBit(i + 1)) {
                    paragraphs[i] = cell.first();
                    missing.clear(i);
                }
            }
        }
        return paragraphs;
    }

    private static void add(List<WordStructureDiff.Change> changes, String label, int original, int revised,
                            WordFormattingValues.Delta delta, ComparisonTableDetail detail) {
        WordStructureDiff.Change item = new WordStructureDiff.Change(ComparisonNavigation.TABLE_LAYOUT, label, original, revised,
            delta.before, delta.after);
        item.table = detail;
        changes.add(item);
    }

    private static String tableLabel(Table table) {
        return "表格 " + (table.index + 1) + " · ";
    }

    /** 已比较过的网格宽度用于识别重复的单元格宽度变化。@author WangYunL */
    static final class GridWidths {
        private final List<String> original;
        private final List<String> revised;
        private final boolean changed;

        private GridWidths(List<String> original, List<String> revised, boolean changed) {
            this.original = original;
            this.revised = revised;
            this.changed = changed;
        }

        private boolean includeCellWidth(Cell before, Cell after) {
            return !changed || !WordTableLayoutProperties.mirrorsGrid(before, original) || !WordTableLayoutProperties.mirrorsGrid(after, revised);
        }
    }
}
