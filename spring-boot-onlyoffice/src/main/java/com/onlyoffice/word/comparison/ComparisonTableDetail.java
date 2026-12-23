package com.onlyoffice.word.comparison;

import com.onlyoffice.word.comparison.WordStructureLayout.Cell;
import com.onlyoffice.word.comparison.WordStructureLayout.Row;
import com.onlyoffice.word.comparison.WordStructureLayout.Table;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 保存某处结构变化关联的两张表，按需投影保留真实跨行与跨列的网格。@author WangYunL */
public final class ComparisonTableDetail {
    private static final int WINDOW_ROWS = 12;
    private static final int WINDOW_COLUMNS = 10;
    private final Side original;
    private final Side revised;
    private final ComparisonTextContext text;

    private ComparisonTableDetail(Side original, Side revised) {
        this(original, revised, null);
    }

    private ComparisonTableDetail(Side original, Side revised, ComparisonTextContext text) {
        this.original = original;
        this.revised = revised;
        this.text = text;
    }

    static ComparisonTableDetail whole(Table original, Table revised) {
        return new ComparisonTableDetail(new Side(original, true), new Side(revised, true));
    }

    static ComparisonTableDetail rows(Table original, Table revised, Set<Integer> removed, Set<Integer> added,
                                      int originalFocus, int revisedFocus) {
        return new ComparisonTableDetail(new Side(original, originalFocus, removed, null),
            new Side(revised, revisedFocus, added, null));
    }

    static ComparisonTableDetail columns(Table original, Table revised) {
        return new ComparisonTableDetail(new Side(original, false), new Side(revised, false));
    }

    /** 版式窗口自动定位列宽变化，并突出覆盖此列的实际单元格。@author WangYunL */
    static ComparisonTableDetail columnLayout(Table original, Table revised, int column) {
        return new ComparisonTableDetail(new Side(original, column), new Side(revised, column));
    }

    static ComparisonTableDetail merge(Row before, Row after, Cell original, Cell revised) {
        return new ComparisonTableDetail(new Side(before.table, before.index, Collections.emptySet(), original),
            new Side(after.table, after.index, Collections.emptySet(), revised));
    }

    /** 以原位文字差异的单元格定位，不将对照参照格当成实际变更。@author WangYunL */
    static ComparisonTableDetail cellText(Cell original, Cell revised, Cell originalReference, Cell revisedReference,
                                          ComparisonTextContext text) {
        return new ComparisonTableDetail(Side.text(original, originalReference), Side.text(revised, revisedReference), text);
    }

    public Window window(int originalRow, int originalColumn, int revisedRow, int revisedColumn) {
        return window(originalRow, originalColumn, revisedRow, revisedColumn, null, false);
    }

    /** 保留当前焦点并可附加同表实际变化，参照格不会作为改动着色。@author WangYunL */
    public Window window(int originalRow, int originalColumn, int revisedRow, int revisedColumn,
                         ComparisonTableGroup group, boolean highlightAll) {
        Set<Cell> oldMarks = highlightAll && group != null ? group.cells(original.table) : Collections.emptySet();
        Set<Cell> newMarks = highlightAll && group != null ? group.cells(revised.table) : Collections.emptySet();
        return new Window(original.slice(originalRow, originalColumn, oldMarks), revised.slice(revisedRow, revisedColumn, newMarks),
            text == null ? null : text.window(), group == null ? null : new Navigation(group));
    }

    public boolean isText() {
        return text != null;
    }

    /** 导出使用相同的逻辑网格，合并格文本放在起点。@author WangYunL */
    public List<List<String>> exportRows(boolean fromOriginal) {
        Table table = tableFor(fromOriginal);
        return WordTableExport.rows(table, table == null ? Collections.emptyList() : regions(table, Collections.emptySet()));
    }

    /** 从本条差异关联的表格生成两侧工作表，单侧不存在时只生成可用侧。@author WangYunL */
    public byte[] exportWorkbook(boolean marked, ComparisonTableGroup group) throws IOException {
        return WordComparisonTableWorkbook.write(original, revised, marked, group);
    }

    Table tableFor(boolean fromOriginal) {
        return (fromOriginal ? original : revised).table;
    }

    Cell changedCell(boolean fromOriginal) {
        Side side = fromOriginal ? original : revised;
        return side.reference ? null : side.focusCell;
    }

    /** 两侧可独立翻到具体行与列，空侧表示原稿或新版不存在对应表格。@author WangYunL */
    public static final class Window {
        public final Grid original;
        public final Grid revised;
        public final Map<String, Map<String, Object>> text;
        public final Navigation navigation;

        Window(Grid original, Grid revised, Map<String, Map<String, Object>> text, Navigation navigation) {
            this.original = original;
            this.revised = revised;
            this.text = text;
            this.navigation = navigation;
        }
    }

    /** 差异编号保持原清单的顺序，与主清单搜索和分页独立。@author WangYunL */
    public static final class Navigation {
        public final List<String> ids;
        public final String scope;

        Navigation(ComparisonTableGroup group) {
            this.ids = Collections.unmodifiableList(group.ids);
            this.scope = group.scope;
        }
    }

    /** 行列编号为 Word 网格的一基序号，视口标记属于本条差异。@author WangYunL */
    public static final class Grid {
        public final int number;
        public final int rows;
        public final int columns;
        public final int firstRow;
        public final int lastRow;
        public final int firstColumn;
        public final int lastColumn;
        public final Set<Integer> changedRows;
        public final List<VisibleCell> cells = new ArrayList<>();
        public Focus focus;

        Grid(Table table, int row, int column, Set<Integer> changedRows) {
            this.number = table.index + 1;
            this.rows = table.rows.size();
            this.columns = table.columns();
            this.firstRow = row + 1;
            this.lastRow = Math.min(row + WINDOW_ROWS, rows);
            this.firstColumn = column + 1;
            this.lastColumn = Math.min(column + WINDOW_COLUMNS, columns);
            this.changedRows = changedRows;
        }
    }

    /** 裁剪到当前页的真实单元格，同时保留原始起点以及跨行跨列大小。@author WangYunL */
    public static final class VisibleCell {
        public final int row;
        public final int column;
        public final int height;
        public final int width;
        public final int sourceRow;
        public final int sourceColumn;
        public final int rowSpan;
        public final int columnSpan;
        public final String text;
        public final boolean changed;
        public final boolean reference;
        public final boolean selected;

        VisibleCell(Region region, Grid grid, boolean changed, boolean reference, boolean selected) {
            this.sourceRow = region.row + 1;
            this.sourceColumn = region.column + 1;
            this.row = Math.max(sourceRow, grid.firstRow);
            this.column = Math.max(sourceColumn, grid.firstColumn);
            this.rowSpan = region.height;
            this.columnSpan = region.width;
            this.height = Math.min(region.row + region.height, grid.lastRow) - row + 1;
            this.width = Math.min(region.column + region.width, grid.lastColumn) - column + 1;
            this.text = region.text;
            this.changed = changed;
            this.reference = reference;
            this.selected = selected;
        }
    }

    /** 使用合并单元格的真实起点，即使分页后焦点暂不可见也可返回。@author WangYunL */
    public static final class Focus {
        public final int row;
        public final int column;
        public final boolean reference;

        Focus(Region region, boolean reference) {
            this.row = region.row + 1;
            this.column = region.column + 1;
            this.reference = reference;
        }
    }

    /** 确定一侧的定位行与关注单元格，同时复用现有解析结果。@author WangYunL */
    static final class Side {
        final Table table;
        final boolean allChanged;
        final int focusRow;
        final Set<Integer> changedRows;
        final Cell focusCell;
        final int layoutColumn;
        final boolean textFocus;
        final boolean reference;

        Side(Table table, boolean allChanged) {
            this(table, 0, Collections.emptySet(), null, allChanged, -1);
        }

        Side(Table table, int column) {
            this(table, 0, Collections.emptySet(), null, false, column);
        }

        Side(Table table, int focusRow, Set<Integer> changedRows, Cell focusCell) {
            this(table, focusRow, changedRows, focusCell, false, -1);
        }

        private Side(Table table, int focusRow, Set<Integer> changedRows, Cell focusCell, boolean allChanged, int layoutColumn) {
            this(table, focusRow, changedRows, focusCell, allChanged, layoutColumn, false, false);
        }

        private Side(Table table, int focusRow, Set<Integer> changedRows, Cell focusCell, boolean allChanged, int layoutColumn,
                     boolean textFocus, boolean reference) {
            this.table = table;
            this.focusRow = focusRow;
            this.changedRows = changedRows;
            this.focusCell = focusCell;
            this.allChanged = allChanged;
            this.layoutColumn = layoutColumn;
            this.textFocus = textFocus;
            this.reference = reference;
        }

        static Side text(Cell changed, Cell reference) {
            Cell focus = changed != null ? changed : reference;
            if (focus == null) {
                return new Side(null, false);
            }
            return new Side(focus.table, focus.row.index, Collections.emptySet(), focus, false, -1, true, changed == null);
        }

        Grid slice(int row, int column, Set<Cell> highlights) {
            if (table == null) {
                return null;
            }
            int focusColumn = focusCell == null ? Math.max(0, layoutColumn) : focusCell.start;
            int rowStart = start(row, focusRow, table.rows.size(), WINDOW_ROWS);
            int colStart = start(column, focusColumn, table.columns(), WINDOW_COLUMNS);
            Set<Integer> highlighted = new HashSet<>(WINDOW_ROWS);
            Grid grid = new Grid(table, rowStart, colStart, highlighted);
            for (int i = rowStart; i < grid.lastRow; i++) {
                if (allChanged || changedRows.contains(i)) {
                    highlighted.add(i + 1);
                }
            }
            for (Region region : regions(table, highlights)) {
                boolean atFocus = region.covers(focusCell);
                if (atFocus && textFocus) {
                    grid.focus = new Focus(region, reference);
                }
                if (region.intersects(grid)) {
                    boolean sameColumn = layoutColumn >= region.column && layoutColumn < region.column + region.width;
                    boolean selectedReference = atFocus && reference;
                    boolean changed = !selectedReference && (atFocus || sameColumn || region.highlight);
                    grid.cells.add(new VisibleCell(region, grid, changed, selectedReference, atFocus && textFocus));
                }
            }
            return grid;
        }

        /** 核对导出按真实合并区域标记整行变更、关注列或差异单元格。@author WangYunL */
        boolean highlights(Region region) {
            boolean affectedColumn = layoutColumn >= region.column && layoutColumn < region.column + region.width;
            if (allChanged || affectedColumn) {
                return true;
            }
            if (!reference && region.covers(focusCell)) {
                return true;
            }
            for (int row = region.row; row < region.row + region.height; row++) {
                if (changedRows.contains(row)) {
                    return true;
                }
            }
            return false;
        }
    }

    private static int start(int requested, int focus, int limit, int pageSize) {
        if (requested > 0) {
            return Math.min(requested - 1, Math.max(0, limit - 1));
        }
        return Math.min(Math.max(0, focus - 2), Math.max(0, limit - pageSize));
    }

    /** 识别旧式横向合并和连续纵向合并，保留逻辑单元格的原始形状。@author WangYunL */
    static List<Region> regions(Table table, Set<Cell> highlights) {
        List<Region> result = new ArrayList<>();
        Map<String, Region> previous = Collections.emptyMap();
        for (Row row : table.rows) {
            Map<String, Region> active = new HashMap<>(row.cells.size());
            for (int index = 0; index < row.cells.size(); index++) {
                Cell cell = row.cells.get(index);
                int width = cell.span;
                boolean highlighted = highlights.contains(cell);
                if (cell.horizontal > 0) {
                    for (int next = index + 1; next < row.cells.size() && row.cells.get(next).horizontal < 0; next++) {
                        width += row.cells.get(next).span;
                        highlighted |= highlights.contains(row.cells.get(next));
                        index = next;
                    }
                }
                String interval = cell.start + "/" + width;
                Region prior = cell.vertical < 0 ? previous.get(interval) : null;
                if (prior == null) {
                    prior = new Region(row.index, cell.start, width, cell);
                    result.add(prior);
                } else {
                    prior.height++;
                }
                prior.highlight |= highlighted;
                if (cell.vertical != 0) {
                    active.put(interval, prior);
                }
            }
            previous = active;
        }
        return result;
    }

    /** 视口计算前的逻辑合并区域，坐标从零开始。@author WangYunL */
    static final class Region {
        final int row;
        final int column;
        final int width;
        final String text;
        final Cell cell;
        boolean highlight;
        int height = 1;

        Region(int row, int column, int width, Cell cell) {
            this.row = row;
            this.column = column;
            this.width = width;
            this.cell = cell;
            this.text = cell.text.toString();
        }

        boolean intersects(Grid grid) {
            return row < grid.lastRow && column < grid.lastColumn
                && row + height >= grid.firstRow && column + width >= grid.firstColumn;
        }

        boolean covers(Cell cell) {
            return cell != null && cell.row.index >= row && cell.row.index < row + height
                && cell.start >= column && cell.start < column + width;
        }
    }
}
