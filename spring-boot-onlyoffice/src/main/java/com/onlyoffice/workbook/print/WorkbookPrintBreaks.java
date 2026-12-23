package com.onlyoffice.workbook.print;

import org.apache.poi.ss.SpreadsheetVersion;
import org.apache.poi.ss.util.CellReference;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.Comparator;
import java.util.NavigableSet;
import java.util.StringJoiner;
import java.util.TreeSet;

import static com.onlyoffice.workbook.xml.WorkbookRuleXml.XLSX;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.attribute;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.enabled;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.named;

/** 核对人为插入的分页位置，按 XLSX 保存的零起点索引转换为工作表地址。@author WangYunL */
final class WorkbookPrintBreaks {
    private static final String BREAK = "brk";
    private static final String MANUAL = "man";
    private static final int ROWS = SpreadsheetVersion.EXCEL2007.getMaxRows();
    private static final int COLUMNS = SpreadsheetVersion.EXCEL2007.getMaxColumns();
    private static final Comparator<Boundary> ORDER = Comparator.comparingInt((Boundary boundary) -> boundary.index)
        .thenComparingInt(boundary -> boundary.from).thenComparingInt(boundary -> boundary.to);
    private final boolean rows;
    private final NavigableSet<Boundary> boundaries = new TreeSet<>(ORDER);

    WorkbookPrintBreaks(Element source, boolean rows) {
        this.rows = rows;
        if (source != null) {
            for (Node node = source.getFirstChild(); node != null; node = node.getNextSibling()) {
                if (named(node, XLSX, BREAK)) {
                    add((Element) node);
                }
            }
        }
    }

    private void add(Element item) {
        if (!enabled(item, MANUAL)) {
            return;
        }
        try {
            int index = Integer.parseInt(attribute(item, "id", "0").trim());
            int from = Integer.parseInt(attribute(item, "min", "0").trim());
            int to = Integer.parseInt(attribute(item, "max", "0").trim());
            int axis = rows ? ROWS : COLUMNS;
            int across = rows ? COLUMNS : ROWS;
            boolean validIndex = index >= 0 && index < axis;
            boolean validRange = from >= 0 && from <= to && to < across;
            if (validIndex && validRange) {
                boundaries.add(new Boundary(index, from, to));
            }
        } catch (NumberFormatException invalid) {
            // 只跳过非法分页索引，继续核对其它有效的手动分页。@author WangYunL
        }
    }

    boolean same(WorkbookPrintBreaks other) {
        return boundaries.equals(other.boundaries);
    }

    String describe() {
        StringJoiner values = new StringJoiner("\n").setEmptyValue("无手动分页");
        for (Boundary boundary : boundaries) {
            if (rows) {
                String from = CellReference.convertNumToColString(boundary.from);
                String to = CellReference.convertNumToColString(boundary.to);
                values.add("第 " + (boundary.index + 1) + " 行前 · " + from + ":" + to + " 列");
            } else {
                values.add(CellReference.convertNumToColString(boundary.index) + " 列前 · 第 "
                    + (boundary.from + 1) + " 至 " + (boundary.to + 1) + " 行");
            }
        }
        return values.toString();
    }

    String firstDifference(WorkbookPrintBreaks other) {
        for (Boundary boundary : boundaries) {
            if (!other.boundaries.contains(boundary)) {
                int row = rows ? boundary.index : boundary.from;
                int column = rows ? boundary.from : boundary.index;
                return CellReference.convertNumToColString(column) + (row + 1);
            }
        }
        return null;
    }

    /** 分页边界及其生效区段用于忽略保存顺序和计数属性。@author WangYunL */
    private static final class Boundary {
        final int index;
        final int from;
        final int to;

        Boundary(int index, int from, int to) {
            this.index = index;
            this.from = from;
            this.to = to;
        }
    }
}
