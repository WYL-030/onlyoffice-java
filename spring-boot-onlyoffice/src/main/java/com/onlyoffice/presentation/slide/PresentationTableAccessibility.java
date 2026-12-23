package com.onlyoffice.presentation.slide;

import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.StringJoiner;

import static com.onlyoffice.presentation.slide.PresentationInspectionGeometry.child;
import static com.onlyoffice.presentation.slide.PresentationInspectionGeometry.flag;

/** 检查幻灯片表格的标题行和合并单元格标记。@author WangYunL */
final class PresentationTableAccessibility {
    private static final String DRAWING = "http://schemas.openxmlformats.org/drawingml/2006/";
    private static final String STRICT_DRAWING = "http://purl.oclc.org/ooxml/drawingml/";
    private static final String ROW = "tr";
    private static final String TABLE_PROPERTIES = "tblPr";
    private static final String HEADER_ROW = "firstRow";
    private static final String CELL = "tc";
    private static final String COLUMN_SPAN = "gridSpan";
    private static final int MAX_REPORTED_HEADERS = 20;

    private PresentationTableAccessibility() {
    }

    static Element table(Element data) {
        if (data == null) {
            return null;
        }
        String uri = data.getAttribute("uri");
        return (DRAWING + "table").equals(uri) || (STRICT_DRAWING + "table").equals(uri) ? child(data, "tbl") : null;
    }

    /** 至少两行才检查是否设置标题行，避免把单行表格当作数据清单。@author WangYunL */
    static boolean missingHeader(Element table) {
        if (hasHeader(table)) {
            return false;
        }
        boolean firstSeen = false;
        for (Node row = table.getFirstChild(); row != null; row = row.getNextSibling()) {
            if (element(row, ROW)) {
                if (firstSeen) {
                    return true;
                }
                firstSeen = true;
            }
        }
        return false;
    }

    /** 合并起点的空标题只记一次，保留对应的原始列范围。@author WangYunL */
    static String blankHeaderDetail(Element table) {
        Element row = child(table, ROW);
        if (!hasHeader(table) || row == null) {
            return "";
        }
        int column = 0;
        int blanks = 0;
        StringJoiner columns = new StringJoiner("、");
        for (Node node = row.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (!element(node, CELL)) {
                continue;
            }
            column++;
            Element cell = (Element) node;
            if (!continuation(cell) && !PresentationDrawingText.containsText(child(cell, "txBody"))) {
                blanks++;
                if (blanks <= MAX_REPORTED_HEADERS) {
                    long lastColumn = column + (long) span(cell, COLUMN_SPAN) - 1;
                    columns.add(lastColumn == column ? Integer.toString(column) : column + "–" + lastColumn);
                }
            }
        }
        if (blanks == 0) {
            return "";
        }
        String more = blanks > MAX_REPORTED_HEADERS ? "，另有 " + (blanks - MAX_REPORTED_HEADERS) + " 个空白标题" : "";
        return "第 " + columns + " 列标题为空" + more;
    }

    private static boolean hasHeader(Element table) {
        return flag(child(table, TABLE_PROPERTIES), HEADER_ROW);
    }

    /** 能读取合并起点跨度或延续单元格即可判定，每张表只记一次。@author WangYunL */
    static boolean mergedCells(Element table) {
        for (Node row = table.getFirstChild(); row != null; row = row.getNextSibling()) {
            if (element(row, ROW) && hasMergedCell(row)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasMergedCell(Node row) {
        for (Node cell = row.getFirstChild(); cell != null; cell = cell.getNextSibling()) {
            if (element(cell, CELL) && merged((Element) cell)) {
                return true;
            }
        }
        return false;
    }

    private static boolean merged(Element cell) {
        return continuation(cell) || span(cell, COLUMN_SPAN) > 1 || span(cell, "rowSpan") > 1;
    }

    private static boolean continuation(Element cell) {
        return flag(cell, "hMerge") || flag(cell, "vMerge");
    }

    private static int span(Element cell, String attribute) {
        if (!cell.hasAttribute(attribute)) {
            return 1;
        }
        try {
            return Math.max(1, Integer.parseInt(cell.getAttribute(attribute).trim()));
        } catch (NumberFormatException ignored) {
            return 1;
        }
    }

    private static boolean element(Node node, String name) {
        return node.getNodeType() == Node.ELEMENT_NODE && name.equals(node.getLocalName());
    }
}
