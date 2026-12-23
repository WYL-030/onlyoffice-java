package com.onlyoffice.workbook.comparison;

import com.fasterxml.jackson.annotation.JsonIgnore;

import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.ReadingOrder;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFColor;
import org.apache.poi.xssf.usermodel.XSSFFont;
import org.apache.poi.xssf.usermodel.XSSFRow;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xssf.usermodel.extensions.XSSFCellBorder;
import org.apache.poi.xssf.usermodel.extensions.XSSFCellBorder.BorderSide;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTBorder;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.StringJoiner;

/** 比较实际的静态外观属性，避免用不同工作簿的样式编号直接判断。@author WangYunL */
public final class WorkbookCellAppearance {
    public static final String KIND = "appearance";
    private static final double TWIPS_PER_POINT = 20d;
    private static final int RGB_LENGTH = 3;
    private static final String ZERO = "0";
    private static final String AUTOMATIC = "自动";
    private static final String THEME_COLOR = "主题色 ";
    private static final String TINT = " · 色调 ";
    private static final String BOLD = "加粗";
    private static final String ITALIC = "斜体";
    private static final String STRIKE = "删除线";
    private static final String SUPERSCRIPT = "上标";
    private static final String SUBSCRIPT = "下标";
    private static final String WRAP = "自动换行";
    private static final String SHRINK = "缩小字体填充";
    private static final String INDENT = "缩进 ";
    private static final String ROTATION = "旋转 ";
    private static final String READING_ORDER = "阅读方向 ";
    private static final String PATH_GRADIENT = "path";
    private static final String[] PATH_EDGES = {"left", "top", "right", "bottom"};
    private static final String[] COLOR_FIELDS = {"rgb", "theme", "indexed", "auto", "tint"};
    private static final String[] GROUPS = {"字体", "填充", "边框", "对齐"};
    private final Map<XSSFWorkbook, Map<Short, List<String>>> cache = new IdentityHashMap<>();

    public Difference compare(XSSFSheet original, int originalRow, int originalColumn, XSSFSheet revised, int revisedRow, int revisedColumn) {
        List<String> before = signature(original, originalRow, originalColumn);
        List<String> after = signature(revised, revisedRow, revisedColumn);
        if (before.equals(after)) {
            return null;
        }
        StringJoiner labels = new StringJoiner("、", "单元格格式 · ", "");
        StringJoiner oldValues = new StringJoiner("\n");
        StringJoiner newValues = new StringJoiner("\n");
        for (int i = 0; i < GROUPS.length; i++) {
            if (!before.get(i).equals(after.get(i))) {
                labels.add(GROUPS[i]);
                oldValues.add(GROUPS[i] + " · " + before.get(i));
                newValues.add(GROUPS[i] + " · " + after.get(i));
            }
        }
        return new Difference(labels.toString(), oldValues.toString(), newValues.toString());
    }

    private List<String> signature(XSSFSheet sheet, int row, int column) {
        XSSFRow line = sheet.getRow(row);
        XSSFCell cell = line == null ? null : line.getCell(column);
        XSSFCellStyle style = effective(sheet, line, cell, column);
        XSSFWorkbook workbook = sheet.getWorkbook();
        return cache.computeIfAbsent(workbook, ignored -> new HashMap<>(32)).computeIfAbsent(style.getIndex(), ignored ->
            Arrays.asList(font(style.getFont()), fill(workbook, style), border(workbook, style), alignment(style)));
    }

    /** 单元格显式样式优先，空位可继续比较行和列的有效默认样式。@author WangYunL */
    static XSSFCellStyle effective(XSSFSheet sheet, XSSFRow line, XSSFCell cell, int column) {
        if (cell != null && cell.getCTCell().isSetS()) {
            return cell.getCellStyle();
        }
        XSSFCellStyle rowStyle = line == null ? null : line.getRowStyle();
        return rowStyle != null ? rowStyle : (XSSFCellStyle) sheet.getColumnStyle(column);
    }

    private static String font(XSSFFont font) {
        StringJoiner items = new StringJoiner(" · ");
        items.add(font.getFontName()).add(decimal(font.getFontHeight() / TWIPS_PER_POINT) + " 磅").add(color(font.getXSSFColor()));
        if (font.getBold()) {
            items.add(BOLD);
        }
        if (font.getItalic()) {
            items.add(ITALIC);
        }
        if (font.getStrikeout()) {
            items.add(STRIKE);
        }
        switch (font.getUnderline()) {
            case Font.U_NONE: break;
            case Font.U_SINGLE: items.add("单下划线"); break;
            case Font.U_DOUBLE: items.add("双下划线"); break;
            case Font.U_SINGLE_ACCOUNTING: items.add("会计单下划线"); break;
            case Font.U_DOUBLE_ACCOUNTING: items.add("会计双下划线"); break;
            default: items.add("下划线 " + font.getUnderline());
        }
        if (font.getTypeOffset() == Font.SS_SUPER) {
            items.add(SUPERSCRIPT);
        }
        if (font.getTypeOffset() == Font.SS_SUB) {
            items.add(SUBSCRIPT);
        }
        return items.toString();
    }

    private static String fill(XSSFWorkbook workbook, XSSFCellStyle style) {
        if (style.getCoreXf().isSetApplyFill() && !style.getCoreXf().getApplyFill()) {
            return "无填充";
        }
        Node fill = workbook.getStylesSource().getFillAt(Math.toIntExact(style.getCoreXf().getFillId())).getCTFill().getDomNode();
        Element gradient = child(fill, "gradientFill");
        if (gradient != null) {
            return gradient(gradient);
        }
        FillPatternType pattern = style.getFillPattern();
        if (pattern == FillPatternType.NO_FILL) {
            return "无填充";
        }
        String foreground = color(style.getFillForegroundXSSFColor());
        return pattern == FillPatternType.SOLID_FOREGROUND ? "纯色 " + foreground
            : "图案 " + pattern.name() + " · 前景 " + foreground + " · 背景 " + color(style.getFillBackgroundXSSFColor());
    }

    /** 精简 OOXML 架构包不暴露渐变类型，按属性和色标读取实际设置。@author WangYunL */
    private static String gradient(Element gradient) {
        String type = gradient.getAttribute("type");
        StringJoiner result = new StringJoiner(" · ");
        if (PATH_GRADIENT.equals(type)) {
            result.add("路径渐变");
            for (String edge : PATH_EDGES) {
                result.add(gradientNumber(gradient, edge));
            }
        } else {
            result.add("线性渐变 " + gradientNumber(gradient, "degree") + "°");
        }
        for (Node node = gradient.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element && "stop".equals(node.getLocalName())) {
                Element stop = (Element) node;
                Element shade = child(stop, "color");
                if (shade != null) {
                    result.add(gradientNumber(stop, "position") + " " + gradientColor(shade));
                }
            }
        }
        return result.toString();
    }

    private static String gradientColor(Element shade) {
        List<String> values = new ArrayList<>(5);
        for (String field : COLOR_FIELDS) {
            String value = shade.getAttribute(field);
            if (!value.isEmpty()) {
                values.add("rgb".equals(field) ? "#" + value.toUpperCase(Locale.ROOT) : field + " " + value);
            }
        }
        return String.join(" · ", values);
    }

    private static String gradientNumber(Element element, String field) {
        String value = element.getAttribute(field);
        if (value.isEmpty()) {
            return ZERO;
        }
        try {
            double number = Double.parseDouble(value);
            return Double.isFinite(number) ? decimal(number) : value;
        } catch (NumberFormatException failure) {
            return value;
        }
    }

    private static Element child(Node parent, String name) {
        for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element && name.equals(node.getLocalName())) {
                return (Element) node;
            }
        }
        return null;
    }

    /** 部分 XLSX 写入边框编号但省略应用标志，保留其实际边框定义。@author WangYunL */
    private static String border(XSSFWorkbook workbook, XSSFCellStyle style) {
        if (style.getCoreXf().isSetApplyBorder() && !style.getCoreXf().getApplyBorder()) {
            return "无边框";
        }
        StringJoiner result = new StringJoiner(" · ").setEmptyValue("无边框");
        XSSFCellBorder definition = workbook.getStylesSource().getBorderAt(Math.toIntExact(style.getCoreXf().getBorderId()));
        edge(result, "上", definition, BorderSide.TOP);
        edge(result, "下", definition, BorderSide.BOTTOM);
        edge(result, "左", definition, BorderSide.LEFT);
        edge(result, "右", definition, BorderSide.RIGHT);
        CTBorder border = definition.getCTBorder();
        boolean hasDiagonal = border.isSetDiagonal() && (border.getDiagonalUp() || border.getDiagonalDown());
        if (hasDiagonal) {
            XSSFColor shade = XSSFColor.from(border.getDiagonal().getColor(), workbook.getStylesSource().getIndexedColors());
            if (shade != null && workbook.getTheme() != null) {
                workbook.getTheme().inheritFromThemeAsRequired(shade);
            }
            String direction = border.getDiagonalUp() ? (border.getDiagonalDown() ? "双对角线" : "上斜线") : "下斜线";
            result.add(direction + " " + border.getDiagonal().getStyle() + " " + color(shade));
        }
        return result.toString();
    }

    private static void edge(StringJoiner result, String name, XSSFCellBorder definition, BorderSide side) {
        BorderStyle style = definition.getBorderStyle(side);
        if (style != BorderStyle.NONE) {
            result.add(name + "边 " + borderLabel(style) + " " + color(definition.getBorderColor(side)));
        }
    }

    private static String borderLabel(BorderStyle style) {
        switch (style) {
            case THIN: return "细线";
            case MEDIUM: return "中线";
            case THICK: return "粗线";
            case DOUBLE: return "双线";
            case DASHED: return "虚线";
            case DOTTED: return "点线";
            case HAIR: return "发丝线";
            case DASH_DOT: return "点划线";
            case DASH_DOT_DOT: return "双点划线";
            default: return style.name();
        }
    }

    private static String alignment(XSSFCellStyle style) {
        StringJoiner result = new StringJoiner(" · ");
        result.add("水平" + horizontal(style)).add("垂直" + vertical(style));
        if (style.getWrapText()) {
            result.add(WRAP);
        }
        if (style.getShrinkToFit()) {
            result.add(SHRINK);
        }
        if (style.getIndention() != 0) {
            result.add(INDENT + style.getIndention());
        }
        if (style.getRotation() != 0) {
            result.add(ROTATION + style.getRotation());
        }
        if (style.getReadingOrder() != ReadingOrder.CONTEXT) {
            result.add(READING_ORDER + style.getReadingOrder());
        }
        return result.toString();
    }

    private static String horizontal(XSSFCellStyle style) {
        switch (style.getAlignment()) {
            case GENERAL: return "常规";
            case LEFT: return "左对齐";
            case CENTER: return "居中";
            case RIGHT: return "右对齐";
            case JUSTIFY: return "两端对齐";
            case FILL: return "填充";
            case DISTRIBUTED: return "分散对齐";
            case CENTER_SELECTION: return "跨列居中";
            default: return style.getAlignment().name();
        }
    }

    private static String vertical(XSSFCellStyle style) {
        switch (style.getVerticalAlignment()) {
            case TOP: return "顶端";
            case CENTER: return "居中";
            case BOTTOM: return "底端";
            case JUSTIFY: return "两端对齐";
            case DISTRIBUTED: return "分散对齐";
            default: return style.getVerticalAlignment().name();
        }
    }

    /** 颜色按工作簿的主题解析后用于单元格样式与条件格式。@author WangYunL */
    public static String color(XSSFColor color) {
        if (color == null || color.isAuto()) {
            return AUTOMATIC;
        }
        byte[] rgb = color.getRGBWithTint();
        if (rgb == null) {
            rgb = color.getRGB();
        }
        if (rgb != null && rgb.length >= RGB_LENGTH) {
            return String.format(Locale.ROOT, "#%02X%02X%02X", rgb[0] & 255, rgb[1] & 255, rgb[2] & 255);
        }
        if (color.isThemed()) {
            return THEME_COLOR + color.getTheme() + TINT + decimal(color.getTint());
        }
        return color.isIndexed() ? "索引色 " + color.getIndexed() : AUTOMATIC;
    }

    private static String decimal(double value) {
        return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
    }

    /** 只保存发生变化的样式组，便于清单和 CSV 阅读。@author WangYunL */
    public static final class Difference {
        /** 单元格外观差异的名称，仅供内部处理，不写入 JSON。@author WangYunL 2026-12-23 */
        @JsonIgnore
        public final String label;
        @JsonIgnore
        public final WorkbookComparisonCell before;
        @JsonIgnore
        public final WorkbookComparisonCell after;

        Difference(String label, String before, String after) {
            this.label = label;
            this.before = WorkbookComparisonCell.appearance(before);
            this.after = WorkbookComparisonCell.appearance(after);
        }
    }
}
