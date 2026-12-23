package com.onlyoffice.workbook.comparison;

import org.apache.poi.ss.SpreadsheetVersion;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.XSSFRow;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTCol;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTCols;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTPane;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTRow;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTSheetFormatPr;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTSheetView;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTSheetViews;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.STPaneState;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.NavigableSet;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.IntPredicate;

/** 对照 XLSX 已保存的行列和窗格设置，连续的相同变化只生成一条范围差异。@author WangYunL */
public final class WorkbookSheetLayout {
    static final String KIND = "layout";
    private static final int MAX_COLUMN = SpreadsheetVersion.EXCEL2007.getMaxColumns();
    private static final int MAX_ROW = SpreadsheetVersion.EXCEL2007.getMaxRows();
    private static final int ROW_UNITS = 20;
    private static final int COLUMN_UNITS = 256;
    private static final String NO_PANE = "无冻结或拆分";
    private final WorkbookComparisonResult result;
    private final WorkbookComparisonResult.SheetPair sheet;

    private WorkbookSheetLayout(WorkbookComparisonResult result, WorkbookComparisonResult.SheetPair sheet) {
        this.result = result;
        this.sheet = sheet;
    }

    static void compare(WorkbookComparisonResult result, WorkbookComparisonResult.SheetPair sheet, XSSFSheet before, XSSFSheet after) {
        WorkbookSheetLayout layout = new WorkbookSheetLayout(result, sheet);
        layout.compareAxis(rows(before), rows(after), true);
        layout.compareAxis(columns(before), columns(after), false);
        layout.add(null, "冻结与拆分窗格", pane(before), pane(after));
    }

    /** 单份工作簿检查复用版式比较的行列与默认可见性规则。@author WangYunL */
    public static HiddenRanges hiddenRows(XSSFSheet sheet) {
        return hidden(rows(sheet), true);
    }

    public static HiddenRanges hiddenColumns(XSSFSheet sheet) {
        return hidden(columns(sheet), false);
    }

    /** 导出使用实际保存的可见性，不受检查页区段显示上限影响。@author WangYunL */
    public static IntPredicate rowVisibility(XSSFSheet sheet) {
        return visibility(rows(sheet));
    }

    public static IntPredicate columnVisibility(XSSFSheet sheet) {
        return visibility(columns(sheet));
    }

    private static IntPredicate visibility(Axis axis) {
        return index -> {
            Band band = axis.band(index + 1);
            return !(band == null ? axis.defaults.hidden : band.dimension.hidden);
        };
    }

    private static HiddenRanges hidden(Axis axis, boolean rows) {
        NavigableSet<Integer> endpoints = new TreeSet<>();
        endpoints.add(1);
        endpoints.add(axis.limit + 1);
        axis.addEndpoints(endpoints);
        HiddenRanges result = new HiddenRanges();
        int previous = 1;
        int start = 0;
        for (int next : endpoints.tailSet(1, false)) {
            Band band = axis.band(previous);
            boolean hidden = band == null ? axis.defaults.hidden : band.dimension.hidden;
            if (hidden && start == 0) {
                start = previous;
            } else if (!hidden && start > 0) {
                result.add(start, previous - 1, rows);
                start = 0;
            }
            previous = next;
        }
        if (start > 0) {
            result.add(start, axis.limit, rows);
        }
        return result;
    }

    private void compareAxis(Axis before, Axis after, boolean rows) {
        add(null, rows ? "默认行布局" : "默认列宽", before.defaults.describe(), after.defaults.describe());
        Set<Integer> endpoints = new TreeSet<>();
        before.addEndpoints(endpoints);
        after.addEndpoints(endpoints);
        Run current = null;
        int from = 0;
        for (int next : endpoints) {
            if (from > 0) {
                current = compareRange(before, after, rows, from, next - 1, current);
            }
            from = next;
        }
        if (current != null) {
            emit(current, rows);
        }
    }

    private Run compareRange(Axis before, Axis after, boolean rows, int from, int to, Run current) {
        Band left = before.band(from);
        Band right = after.band(from);
        boolean hasOverride = left != null || right != null;
        Dimension original = left == null ? before.defaults : left.dimension;
        Dimension revised = right == null ? after.defaults : right.dimension;
        boolean changed = hasOverride && !original.same(revised);
        if (changed && current != null && current.same(original, revised)) {
            current.to = to;
            return current;
        }
        if (current != null) {
            emit(current, rows);
        }
        return changed ? new Run(from, to, original, revised) : null;
    }

    private void emit(Run run, boolean rows) {
        String size = rows ? "行高" : "列宽";
        String visibility = rows ? "行可见性" : "列可见性";
        String label = run.original.size.equals(run.revised.size) ? visibility : size;
        if (!run.original.size.equals(run.revised.size) && run.original.hidden != run.revised.hidden) {
            label = size + "、" + visibility;
        }
        String from = rows ? String.valueOf(run.from) : CellReference.convertNumToColString(run.from - 1);
        String to = rows ? String.valueOf(run.to) : CellReference.convertNumToColString(run.to - 1);
        add(from + ":" + to, label, run.original.describe(), run.revised.describe());
    }

    private void add(String address, String label, String before, String after) {
        if (!before.equals(after)) {
            result.add(sheet, KIND, address, label, WorkbookComparisonCell.structure(before), WorkbookComparisonCell.structure(after));
        }
    }

    private static Axis rows(XSSFSheet source) {
        CTSheetFormatPr settings = source.getCTWorksheet().getSheetFormatPr();
        double defaultHeight = settings == null ? source.getDefaultRowHeightInPoints() : settings.getDefaultRowHeight();
        String size = length(defaultHeight, ROW_UNITS, " 磅");
        Axis axis = new Axis(new Dimension(size, settings != null && settings.getZeroHeight()), MAX_ROW);
        for (Row row : source) {
            CTRow definition = ((XSSFRow) row).getCTRow();
            String height = definition.isSetHt() ? length(definition.getHt(), ROW_UNITS, " 磅") : size;
            int number = row.getRowNum() + 1;
            axis.add(number, number, new Dimension(height, definition.getHidden()));
        }
        return axis;
    }

    private static Axis columns(XSSFSheet source) {
        CTSheetFormatPr settings = source.getCTWorksheet().getSheetFormatPr();
        String size = settings != null && settings.isSetDefaultColWidth()
            ? length(settings.getDefaultColWidth(), COLUMN_UNITS, " 字符宽")
            : "按基础宽度计算（" + source.getDefaultColumnWidth() + " 字符）";
        Axis axis = new Axis(new Dimension(size, false), MAX_COLUMN);
        for (CTCols group : source.getCTWorksheet().getColsList()) {
            for (CTCol column : group.getColList()) {
                String width = column.isSetWidth() ? length(column.getWidth(), COLUMN_UNITS, " 字符宽") : size;
                axis.add(column.getMin(), column.getMax(), new Dimension(width, column.getHidden()));
            }
        }
        return axis;
    }

    /** 保存的活动选区与滚动位置会变化，窗格差异仅核对拆分方式和边界。@author WangYunL */
    public static String pane(XSSFSheet source) {
        CTSheetViews views = source.getCTWorksheet().getSheetViews();
        if (views == null) {
            return NO_PANE;
        }
        for (CTSheetView view : views.getSheetViewList()) {
            if (view.getWorkbookViewId() == 0) {
                return describePane(view.getPane());
            }
        }
        return NO_PANE;
    }

    /** 合并邻接的隐藏区段并保留总量，默认隐藏时无需枚举整张表。@author WangYunL */
    public static final class HiddenRanges {
        private static final int MAX_RANGES = 80;
        public final List<String> ranges = new ArrayList<>();
        public int count;
        public int omittedRanges;

        private void add(int from, int to, boolean rows) {
            count += to - from + 1;
            if (ranges.size() >= MAX_RANGES) {
                omittedRanges++;
                return;
            }
            String first = rows ? Integer.toString(from) : CellReference.convertNumToColString(from - 1);
            String last = rows ? Integer.toString(to) : CellReference.convertNumToColString(to - 1);
            ranges.add(from == to ? first : first + ":" + last);
        }
    }

    private static String describePane(CTPane pane) {
        if (pane == null) {
            return NO_PANE;
        }
        double columns = pane.getXSplit();
        double rows = pane.getYSplit();
        if (columns == 0 && rows == 0) {
            return NO_PANE;
        }
        STPaneState.Enum state = pane.getState();
        if (state == STPaneState.FROZEN || state == STPaneState.FROZEN_SPLIT) {
            String mode = state == STPaneState.FROZEN_SPLIT ? "冻结拆分" : "冻结";
            return mode + " " + (long) rows + " 行 · " + (long) columns + " 列";
        }
        return "拆分位置 · 横向 " + length(columns / ROW_UNITS, ROW_UNITS, " 磅")
            + " · 纵向 " + length(rows / ROW_UNITS, ROW_UNITS, " 磅");
    }

    private static String length(double value, int units, String suffix) {
        double stored = Math.round(value * units) / (double) units;
        return BigDecimal.valueOf(stored).stripTrailingZeros().toPlainString() + suffix;
    }

    /** 按写入的区段查询有效布局，空白区域直接使用工作表默认配置。@author WangYunL */
    private static final class Axis {
        final Dimension defaults;
        final int limit;
        final NavigableMap<Integer, Band> bands = new TreeMap<>();

        Axis(Dimension defaults, int limit) {
            this.defaults = defaults;
            this.limit = limit;
        }

        void add(long from, long to, Dimension dimension) {
            if (from < 1 || to < from || to > limit || dimension.same(defaults)) {
                return;
            }
            bands.put((int) from, new Band((int) to, dimension));
        }

        void addEndpoints(Set<Integer> endpoints) {
            bands.forEach((from, band) -> {
                endpoints.add(from);
                endpoints.add(band.to + 1);
            });
        }

        Band band(int number) {
            Map.Entry<Integer, Band> entry = bands.floorEntry(number);
            return entry == null || entry.getValue().to < number ? null : entry.getValue();
        }
    }

    /** 区段保留末端位置及实际行列设置，避免将列组展开为单元格。@author WangYunL */
    private static final class Band {
        final int to;
        final Dimension dimension;

        Band(int to, Dimension dimension) {
            this.to = to;
            this.dimension = dimension;
        }
    }

    /** 连续且左右设置完全相同的差异合并成一个范围。@author WangYunL */
    private static final class Run {
        final int from;
        int to;
        final Dimension original;
        final Dimension revised;

        Run(int from, int to, Dimension original, Dimension revised) {
            this.from = from;
            this.to = to;
            this.original = original;
            this.revised = revised;
        }

        boolean same(Dimension before, Dimension after) {
            return original.same(before) && revised.same(after);
        }
    }

    /** 大小和显示状态各自读取，隐藏的行列仍可保留自定义宽高。@author WangYunL */
    private static final class Dimension {
        final String size;
        final boolean hidden;

        Dimension(String size, boolean hidden) {
            this.size = size;
            this.hidden = hidden;
        }

        boolean same(Dimension other) {
            return hidden == other.hidden && size.equals(other.size);
        }

        String describe() {
            return size + (hidden ? " · 隐藏" : " · 可见");
        }
    }
}
