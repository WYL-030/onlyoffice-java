package com.onlyoffice.word.comparison;

import com.onlyoffice.word.xml.WordMarkPart;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.io.IOException;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** 读取实际表格、单元格和图片的段落位置，段落编号与原位文字标记使用同一遍历顺序。@author WangYunL */
final class WordStructureLayout {
    private static final String MC = "http://schemas.openxmlformats.org/markup-compatibility/2006";
    private static final String DELETION = "del";
    private static final String MOVE_FROM = "moveFrom";
    private static final String PARAGRAPH = "p";
    private static final String TABLE = "tbl";
    private static final String ROW = "tr";
    private static final String TEXT = "t";
    private static final String MERGE_START = "restart";
    private static final String CELL = "tc";
    private static final String VAL = "val";
    static final int MAX_OBJECTS = 20000;
    private static final int MAX_DEPTH = 128;
    private static final int EXCERPT = 48;
    final List<Table> tables = new ArrayList<>();
    final List<Image> images = new ArrayList<>();
    final List<Cell> locations = new ArrayList<>();
    /** 比较文字按原始段落节点查找单元格，避免用不同扫描器的序号推断归属。@author WangYunL */
    final Map<Element, Cell> cellsByParagraph = new IdentityHashMap<>();
    private final String part;
    private final WordStructureMedia media;
    private final Map<String, Element> rels;
    private int objects;

    WordStructureLayout(String part, Document document, Document relations, WordStructureMedia media) throws IOException {
        this.part = part;
        this.media = media;
        this.rels = WordStructureMedia.relationships(relations);
        if (document != null) {
            scan(document.getDocumentElement(), null, null, null, -1, true, 0);
        }
    }

    private void scan(Element element, Table table, Row row, Cell cell, int paragraph,
                      boolean shown, int depth) throws IOException {
        if (depth > MAX_DEPTH) {
            throw MarkedDocxPair.tooLarge();
        }
        String name = WordMarkPart.wordName(element);
        if (DELETION.equals(name) || MOVE_FROM.equals(name)) {
            return;
        }
        if (PARAGRAPH.equals(name)) {
            paragraph = locations.size();
            locations.add(shown ? cell : null);
            if (shown && cell != null) {
                cell.paragraphs.add(paragraph);
                cellsByParagraph.put(element, cell);
                if (cell.table.first < 0) {
                    cell.table.first = paragraph;
                }
            }
        }
        if (shown) {
            if (TABLE.equals(name)) {
                count();
                table = new Table(tables.size(), element);
                tables.add(table);
                row = null;
                cell = null;
                table.grid = declaredColumns(element);
            } else if (ROW.equals(name) && table != null) {
                count();
                row = new Row(table, table.rows.size(), element);
                table.rows.add(row);
                cell = null;
            } else if (CELL.equals(name) && row != null) {
                count();
                cell = new Cell(row, element);
                row.cells.add(cell);
                row.usedColumns += cell.span;
            } else if (TEXT.equals(name) && cell != null && cell.text.length() < EXCERPT) {
                String text = element.getTextContent();
                cell.text.append(text, 0, Math.min(EXCERPT - cell.text.length(), text.length()));
            } else {
                WordStructureMedia.Source image = media.image(element, part, rels);
                if (image != null) {
                    count();
                    images.add(new Image(paragraph, image, images.size()));
                }
            }
        }
        boolean alternate = MC.equals(element.getNamespaceURI()) && "AlternateContent".equals(element.getLocalName());
        boolean used = false;
        for (Node child = element.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child instanceof Element) {
                boolean use = shown && (!alternate || !used);
                scan((Element) child, table, row, cell, paragraph, use, depth + 1);
                used = true;
            }
        }
    }

    private void count() {
        if (++objects > MAX_OBJECTS) {
            throw MarkedDocxPair.tooLarge();
        }
    }

    private static Element child(Element parent, String name) {
        if (parent != null) {
            for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
                if (name.equals(WordMarkPart.wordName(n))) {
                    return (Element) n;
                }
            }
        }
        return null;
    }

    private static int declaredColumns(Element element) {
        Element grid = child(element, "tblGrid");
        int size = 0;
        if (grid != null) {
            for (Node n = grid.getFirstChild(); n != null; n = n.getNextSibling()) {
                if ("gridCol".equals(WordMarkPart.wordName(n))) {
                    size++;
                }
            }
        }
        return size;
    }

    private static int value(Element props, String name, int fallback) {
        Element e = child(props, name);
        if (e == null) {
            return fallback;
        }
        try {
            int result = Integer.parseInt(e.getAttributeNS(e.getNamespaceURI(), VAL));
            if (result > MAX_OBJECTS) {
                throw MarkedDocxPair.tooLarge();
            }
            return Math.max(fallback, result);
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static int merge(Element props, String name) {
        Element e = child(props, name);
        if (e == null) {
            return 0;
        }
        return MERGE_START.equals(e.getAttributeNS(e.getNamespaceURI(), VAL)) ? 1 : -1;
    }

    /** 一次实际显示的图片引用，序号基于所属正文部件。@author WangYunL */
    static final class Image {
        final int paragraph;
        final int index;
        final String key;
        final WordStructureMedia.Source source;
        Image(int paragraph, WordStructureMedia.Source source, int index) {
            this.paragraph = paragraph;
            this.key = source.key;
            this.source = source;
            this.index = index;
        }
    }

    /** 表格保留原节点，匹配后可读取版式字段而不改写布局。@author WangYunL */
    static final class Table {
        final int index;
        final List<Row> rows = new ArrayList<>();
        final Element element;
        int first = -1;
        int grid;
        Table(int index, Element element) {
            this.index = index;
            this.element = element;
        }

        int columns() {
            int result = grid;
            for (Row r : rows) {
                result = Math.max(result, r.before + r.usedColumns + r.after);
            }
            return result;
        }

        String key() {
            return rows.isEmpty() ? "" : rows.get(0).key();
        }
    }

    /** 一行在网格上的起止留白与单元格顺序。@author WangYunL */
    static final class Row {
        final Table table;
        final Element element;
        final int index;
        final List<Cell> cells = new ArrayList<>();
        final int before;
        final int after;
        int usedColumns;
        Row(Table table, int index, Element element) {
            this.table = table;
            this.element = element;
            this.index = index;
            Element props = child(element, "trPr");
            before = value(props, "gridBefore", 0);
            after = value(props, "gridAfter", 0);
        }
        int first() {
            return cells.isEmpty() ? table.first : cells.get(0).first();
        }
        String key() {
            return cells.isEmpty() ? "" : cells.get(0).text.toString();
        }
    }

    /** 保存单元格范围、横纵合并状态及可定位的文字段落。@author WangYunL */
    static final class Cell {
        final Row row;
        final Table table;
        final Element element;
        final int index;
        final int start;
        final int span;
        final int horizontal;
        final int vertical;
        final StringBuilder text = new StringBuilder();
        final List<Integer> paragraphs = new ArrayList<>();
        Cell(Row row, Element element) {
            this.row = row;
            this.table = row.table;
            this.element = element;
            this.index = row.cells.size();
            this.start = row.before + row.usedColumns;
            Element props = child(element, "tcPr");
            this.span = value(props, "gridSpan", 1);
            this.horizontal = merge(props, "hMerge");
            this.vertical = merge(props, "vMerge");
        }
        int first() { return paragraphs.isEmpty() ? table.first : paragraphs.get(0); }
        boolean merged() { return span > 1 || horizontal != 0 || vertical != 0; }
        boolean sameMerge(Cell other) {
            return span == other.span && horizontal == other.horizontal && vertical == other.vertical;
        }
    }
}
