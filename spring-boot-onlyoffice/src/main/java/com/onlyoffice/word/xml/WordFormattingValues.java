package com.onlyoffice.word.xml;

import com.fasterxml.jackson.annotation.JsonIgnore;

import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.Locale;
import java.util.Map;
import java.util.StringJoiner;

/** 将常用 Word 格式标准化，避免属性顺序和常见等价写法被误判。@author WangYunL */
public final class WordFormattingValues {
    private static final int MAX_VALUE = 100;
    private static final String VALUE = "val";

    public enum Field {
        /** 通用文字加粗。 */
        BOLD("加粗", "否"),
        /** 复杂文种加粗。 */
        BOLD_COMPLEX("复杂文字加粗", "否"),
        /** 通用文字斜体。 */
        ITALIC("斜体", "否"),
        /** 复杂文种斜体。 */
        ITALIC_COMPLEX("复杂文字斜体", "否"),
        /** 单删除线。 */
        STRIKE("删除线", "否"),
        /** 双删除线。 */
        DOUBLE_STRIKE("双删除线", "否"),
        /** 下划线线型。 */
        UNDERLINE("下划线", "无"),
        /** 通用文字字号。 */
        SIZE("字号", "默认"),
        /** 复杂文种字号。 */
        SIZE_COMPLEX("复杂文字字号", "默认"),
        /** 文字前景色。 */
        COLOR("文字颜色", "自动"),
        /** ASCII 字体。 */
        ASCII_FONT("西文字体", "默认"),
        /** 扩展西文字体。 */
        ANSI_FONT("扩展西文字体", "默认"),
        /** 东亚文字字体。 */
        EAST_ASIA_FONT("东亚字体", "默认"),
        /** 复杂文种字体。 */
        COMPLEX_FONT("复杂文字字体", "默认"),
        /** 上标与下标。 */
        VERTICAL("上下标", "基线");

        final String label;
        final String fallback;

        Field(String label, String fallback) {
            this.label = label;
            this.fallback = fallback;
        }
    }

    private WordFormattingValues() {
    }

    public static Element child(Element node, String name) {
        if (node == null) {
            return null;
        }
        for (Node item = node.getFirstChild(); item != null; item = item.getNextSibling()) {
            if (name.equals(WordMarkPart.wordName(item))) {
                return (Element) item;
            }
        }
        return null;
    }

    public static String value(Element node) {
        return attribute(node, VALUE);
    }

    public static String attribute(Element node, String key) {
        return node == null ? "" : node.getAttributeNS(node.getNamespaceURI(), key);
    }

    public static boolean enabled(String value) {
        return !"0".equals(value) && !"false".equalsIgnoreCase(value) && !"off".equalsIgnoreCase(value);
    }

    static void run(Map<Field, String> result, Element properties, boolean styleToggle) {
        if (properties == null) {
            return;
        }
        toggle(result, properties, "b", Field.BOLD, styleToggle);
        toggle(result, properties, "bCs", Field.BOLD_COMPLEX, styleToggle);
        toggle(result, properties, "i", Field.ITALIC, styleToggle);
        toggle(result, properties, "iCs", Field.ITALIC_COMPLEX, styleToggle);
        toggle(result, properties, "strike", Field.STRIKE, styleToggle);
        toggle(result, properties, "dstrike", Field.DOUBLE_STRIKE, styleToggle);
        size(result, properties, "sz", Field.SIZE);
        size(result, properties, "szCs", Field.SIZE_COMPLEX);
        underline(result, child(properties, "u"));
        color(result, child(properties, "color"));
        fonts(result, child(properties, "rFonts"));
        vertical(result, value(child(properties, "vertAlign")));
    }

    private static void vertical(Map<Field, String> result, String value) {
        switch (value) {
            case "baseline": put(result, Field.VERTICAL, "基线"); break;
            case "superscript": put(result, Field.VERTICAL, "上标"); break;
            case "subscript": put(result, Field.VERTICAL, "下标"); break;
            default: put(result, Field.VERTICAL, value);
        }
    }

    private static void toggle(Map<Field, String> result, Element properties, String name, Field field, boolean styleToggle) {
        Element element = child(properties, name);
        if (element == null) {
            return;
        }
        boolean configured = enabled(value(element));
        if (!styleToggle) {
            put(result, field, configured ? "是" : field.fallback);
        } else if (configured) {
            put(result, field, result.containsKey(field) ? field.fallback : "是");
        }
    }

    private static void size(Map<Field, String> result, Element properties, String name, Field field) {
        String value = value(child(properties, name));
        if (value.isEmpty()) {
            return;
        }
        try {
            int halfPoints = Integer.parseInt(value);
            String point = Integer.toString(halfPoints / 2) + (halfPoints % 2 == 0 ? "" : ".5");
            put(result, field, point + " 磅");
        } catch (NumberFormatException invalid) {
            put(result, field, value);
        }
    }

    private static void underline(Map<Field, String> result, Element element) {
        if (element == null) {
            return;
        }
        String style = value(element);
        switch (style) {
            case "none": put(result, Field.UNDERLINE, "无"); break;
            case "":
            case "single": put(result, Field.UNDERLINE, "单线"); break;
            case "double": put(result, Field.UNDERLINE, "双线"); break;
            default: put(result, Field.UNDERLINE, style);
        }
    }

    private static void color(Map<Field, String> result, Element element) {
        if (element == null) {
            return;
        }
        String theme = attribute(element, "themeColor");
        String value = value(element);
        if (!theme.isEmpty()) {
            String tint = attribute(element, "themeTint");
            String shade = attribute(element, "themeShade");
            String suffix = (tint.isEmpty() ? "" : " 色调 " + tint) + (shade.isEmpty() ? "" : " 深度 " + shade);
            put(result, Field.COLOR, "主题 " + theme + suffix);
        } else if (!value.isEmpty()) {
            put(result, Field.COLOR, "auto".equalsIgnoreCase(value) ? "自动" : "#" + value.toUpperCase(Locale.ROOT));
        }
    }

    private static void fonts(Map<Field, String> result, Element element) {
        font(result, element, "ascii", "asciiTheme", Field.ASCII_FONT);
        font(result, element, "hAnsi", "hAnsiTheme", Field.ANSI_FONT);
        font(result, element, "eastAsia", "eastAsiaTheme", Field.EAST_ASIA_FONT);
        font(result, element, "cs", "cstheme", Field.COMPLEX_FONT);
    }

    private static void font(Map<Field, String> result, Element element, String name, String themeName, Field field) {
        String theme = attribute(element, themeName);
        put(result, field, theme.isEmpty() ? attribute(element, name) : "主题 " + theme);
    }

    private static void put(Map<Field, String> result, Field field, String value) {
        if (field.fallback.equals(value)) {
            result.remove(field);
        } else if (!value.isEmpty()) {
            result.put(field, bounded(value));
        }
    }

    private static String bounded(String value) {
        if (value.length() <= MAX_VALUE) {
            return value;
        }
        int end = Character.isHighSurrogate(value.charAt(MAX_VALUE - 1)) ? MAX_VALUE - 1 : MAX_VALUE;
        return value.substring(0, end);
    }

    static String alignment(String value) {
        switch (value) {
            case "":
            case "left": return "左对齐";
            case "center": return "居中";
            case "right": return "右对齐";
            case "both": return "两端对齐";
            case "distribute": return "分散对齐";
            case "start": return "起始侧对齐";
            case "end": return "结束侧对齐";
            default: return bounded(value);
        }
    }

    public static Delta between(Map<Field, String> before, Map<Field, String> after) {
        if (before.equals(after)) {
            return null;
        }
        StringJoiner oldText = new StringJoiner("；");
        StringJoiner newText = new StringJoiner("；");
        for (Field field : Field.values()) {
            String left = before.getOrDefault(field, field.fallback);
            String right = after.getOrDefault(field, field.fallback);
            if (!left.equals(right)) {
                oldText.add(field.label + " " + left);
                newText.add(field.label + " " + right);
            }
        }
        return new Delta(oldText.toString(), newText.toString());
    }

    /** 记录本段发生变化的属性及两侧的实际值。@author WangYunL */
    public static final class Delta {
        /** 比较前的格式值，仅供内部处理，不写入 JSON。@author WangYunL 2026-12-23 */
        @JsonIgnore
        public final String before;
        @JsonIgnore
        public final String after;

        public Delta(String before, String after) {
            this.before = before;
            this.after = after;
        }

        public boolean same(Delta other) {
            return before.equals(other.before) && after.equals(other.after);
        }
    }
}
