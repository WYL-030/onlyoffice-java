package com.onlyoffice.word.comparison;

import com.onlyoffice.word.comparison.WordStructureLayout.Cell;
import com.onlyoffice.word.xml.WordFormattingValues;
import com.onlyoffice.word.xml.WordMarkPart;

import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.StringJoiner;
import java.util.regex.Pattern;

/** 读取表格、行和单元格的直接版式属性，统一常见的 Word 计量单位。@author WangYunL */
final class WordTableLayoutProperties {
    private static final String AUTO = "自动";
    private static final String INHERITED = "沿用样式";
    private static final String VALUE = "val";
    private static final String FILL = "fill";
    private static final String COLOR = "color";
    private static final String WIDTH = "w";
    private static final String SHADING = "shd";
    private static final String POINT = " 磅";
    private static final int MAX_VALUE = 80;
    private static final BigDecimal TWIPS_PER_POINT = BigDecimal.valueOf(20);
    private static final BigDecimal BORDER_UNITS_PER_POINT = BigDecimal.valueOf(8);
    private static final BigDecimal UNITS_PER_PERCENT = BigDecimal.valueOf(50);
    private static final Pattern DECIMAL = Pattern.compile("[+-]?\\d{1,12}(?:\\.\\d{1,6})?");
    private static final List<String> BORDER_NAMES = Arrays.asList("top", "bottom", "left", "right", "start", "end",
        "insideH", "insideV", "tl2br", "tr2bl");
    private static final List<String> BORDER_LABELS = Arrays.asList("上", "下", "左", "右", "起始侧", "结束侧",
        "内部横线", "内部竖线", "左上到右下", "右上到左下");

    private WordTableLayoutProperties() {
    }

    static List<String> columns(Element table) {
        Element grid = WordFormattingValues.child(table, "tblGrid");
        List<String> widths = new ArrayList<>();
        if (grid != null) {
            for (Node node = grid.getFirstChild(); node != null; node = node.getNextSibling()) {
                if ("gridCol".equals(WordMarkPart.wordName(node))) {
                    if (widths.size() >= WordStructureLayout.MAX_OBJECTS) {
                        throw MarkedDocxPair.tooLarge();
                    }
                    widths.add(scaled(attribute((Element) node, WIDTH), TWIPS_PER_POINT, POINT, AUTO));
                }
            }
        }
        return widths;
    }

    static Map<String, String> table(Element table) {
        Element props = WordFormattingValues.child(table, "tblPr");
        Map<String, String> fields = new LinkedHashMap<>(5);
        fields.put("表格首选宽度", width(WordFormattingValues.child(props, "tblW")));
        String layout = attribute(WordFormattingValues.child(props, "tblLayout"), "type");
        fields.put("布局", "fixed".equals(layout) ? "固定" : AUTO);
        scenery(fields, props, "tblBorders");
        return fields;
    }

    static Map<String, String> row(Element row) {
        Element props = WordFormattingValues.child(row, "trPr");
        Element height = WordFormattingValues.child(props, "trHeight");
        String rule = attribute(height, "hRule");
        String value = attribute(height, VALUE);
        Map<String, String> fields = new LinkedHashMap<>(4);
        fields.put("行高", rowHeight(rule, value));
        scenery(fields, WordFormattingValues.child(row, "tblPrEx"), "tblBorders");
        return fields;
    }

    static Map<String, String> cell(Element cell, boolean compareWidth) {
        Element props = WordFormattingValues.child(cell, "tcPr");
        Map<String, String> fields = new LinkedHashMap<>(4);
        if (compareWidth) {
            fields.put("单元格首选宽度", width(WordFormattingValues.child(props, "tcW")));
        }
        scenery(fields, props, "tcBorders");
        return fields;
    }

    /** 单列单元格宽度与网格列完全相同时，优先由列宽差异表示。@author WangYunL */
    static boolean mirrorsGrid(Cell cell, List<String> grid) {
        if (cell.span != 1 || cell.start >= grid.size()) {
            return false;
        }
        String gridWidth = grid.get(cell.start);
        String declared = width(WordFormattingValues.child(WordFormattingValues.child(cell.element, "tcPr"), "tcW"));
        return gridWidth.endsWith(POINT) && declared.equals(gridWidth);
    }

    private static void scenery(Map<String, String> fields, Element properties, String borders) {
        fields.put("边框", borders(WordFormattingValues.child(properties, borders)));
        fields.put("底纹", shading(WordFormattingValues.child(properties, SHADING)));
    }

    static WordFormattingValues.Delta between(Map<String, String> before, Map<String, String> after) {
        if (before.equals(after)) {
            return null;
        }
        StringJoiner oldText = new StringJoiner("；");
        StringJoiner newText = new StringJoiner("；");
        before.forEach((label, oldValue) -> {
            String newValue = after.get(label);
            if (!oldValue.equals(newValue)) {
                oldText.add(label + " " + oldValue);
                newText.add(label + " " + newValue);
            }
        });
        return new WordFormattingValues.Delta(oldText.toString(), newText.toString());
    }

    private static String width(Element element) {
        String type = attribute(element, "type");
        String value = attribute(element, WIDTH);
        switch (type) {
            case "nil": return "未设宽度约束";
            case "pct": return value.endsWith("%") ? scaled(value.substring(0, value.length() - 1), BigDecimal.ONE, "%", AUTO)
                : scaled(value, UNITS_PER_PERCENT, "%", AUTO);
            case "dxa": return scaled(value, TWIPS_PER_POINT, POINT, AUTO);
            default: return AUTO;
        }
    }

    private static String rowHeight(String rule, String value) {
        switch (rule) {
            case "exact": return "固定 " + scaled(value, TWIPS_PER_POINT, POINT, AUTO);
            case "atLeast": return "至少 " + scaled(value, TWIPS_PER_POINT, POINT, AUTO);
            case "":
                return value.isEmpty() ? AUTO : "至少 " + scaled(value, TWIPS_PER_POINT, POINT, AUTO);
            default: return AUTO;
        }
    }

    private static String scaled(String value, BigDecimal divisor, String unit, String fallback) {
        if (value.isEmpty()) {
            return fallback;
        }
        if (!DECIMAL.matcher(value).matches()) {
            return value;
        }
        try {
            return new BigDecimal(value).divide(divisor).stripTrailingZeros().toPlainString() + unit;
        } catch (NumberFormatException | ArithmeticException failure) {
            return value;
        }
    }

    private static String borders(Element container) {
        StringJoiner result = new StringJoiner("、");
        for (int i = 0; i < BORDER_NAMES.size(); i++) {
            Element edge = WordFormattingValues.child(container, BORDER_NAMES.get(i));
            String style = attribute(edge, VALUE);
            if (style.isEmpty()) {
                continue;
            }
            String label = BORDER_LABELS.get(i);
            if ("nil".equals(style) || "none".equals(style)) {
                result.add(label + " 无");
            } else {
                String size = scaled(attribute(edge, "sz"), BORDER_UNITS_PER_POINT, POINT, "");
                String color = color(edge, COLOR, "themeColor");
                result.add((label + " " + lineStyle(style) + " " + size + " " + color).trim());
            }
        }
        return result.length() == 0 ? INHERITED : result.toString();
    }

    private static String lineStyle(String style) {
        switch (style) {
            case "single": return "单实线";
            case "double": return "双线";
            case "dotted": return "点线";
            case "dashed": return "虚线";
            default: return style;
        }
    }

    private static String shading(Element element) {
        if (element == null) {
            return INHERITED;
        }
        String pattern = attribute(element, VALUE);
        String fill = color(element, FILL, "themeFill");
        switch (pattern) {
            case "nil": return "无底纹";
            case "":
            case "clear": return fill.isEmpty() ? "无填充" : fill;
            default:
                String foreground = color(element, COLOR, "themeColor");
                return "图案 " + pattern + " " + foreground + " 底色 " + (fill.isEmpty() ? AUTO : fill);
        }
    }

    private static String color(Element element, String valueKey, String themeKey) {
        String theme = attribute(element, themeKey);
        if (!theme.isEmpty()) {
            StringJoiner display = new StringJoiner(" ");
            display.add("主题").add(theme);
            String prefix = FILL.equals(valueKey) ? "themeFill" : "theme";
            addTone(display, element, prefix + "Tint", "色调");
            addTone(display, element, prefix + "Shade", "深度");
            return display.toString();
        }
        String raw = attribute(element, valueKey);
        if (raw.isEmpty()) {
            return "";
        }
        return "auto".equalsIgnoreCase(raw) ? AUTO : "#" + raw.toUpperCase(Locale.ROOT);
    }

    private static void addTone(StringJoiner value, Element element, String key, String label) {
        String tone = attribute(element, key);
        if (!tone.isEmpty()) {
            value.add(label).add(tone.toUpperCase(Locale.ROOT));
        }
    }

    private static String attribute(Element element, String key) {
        String value = WordFormattingValues.attribute(element, key).trim();
        if (value.length() <= MAX_VALUE) {
            return value;
        }
        int end = Character.isHighSurrogate(value.charAt(MAX_VALUE - 1)) ? MAX_VALUE - 1 : MAX_VALUE;
        return value.substring(0, end);
    }
}
