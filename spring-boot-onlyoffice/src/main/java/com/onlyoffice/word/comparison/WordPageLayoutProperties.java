package com.onlyoffice.word.comparison;

import com.onlyoffice.word.xml.WordFormattingValues;
import com.onlyoffice.word.xml.WordMarkPart;

import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import java.util.regex.Pattern;

/** 读取一节的纸张、边距与分栏声明，统一常见 Word 数值格式。@author WangYunL */
final class WordPageLayoutProperties {
    private static final String DEFAULT = "默认";
    private static final String SPACE = "space";
    private static final String WIDTH = "w";
    private static final String EQUAL_WIDTH = "equalWidth";
    private static final String SINGLE_COLUMN = "1";
    private static final int MAX_COLUMNS = 128;
    private static final int MAX_VALUE = 80;
    private static final BigDecimal TWIPS_PER_POINT = BigDecimal.valueOf(20);
    private static final Pattern TWIPS = Pattern.compile("[+-]?\\d{1,12}");

    private WordPageLayoutProperties() {
    }

    static Map<String, String> read(Element section) {
        Map<String, String> fields = new LinkedHashMap<>(14);
        Element paper = WordFormattingValues.child(section, "pgSz");
        fields.put("纸张宽度", distance(attribute(paper, WIDTH), DEFAULT));
        fields.put("纸张高度", distance(attribute(paper, "h"), DEFAULT));
        String orientation = attribute(paper, "orient");
        fields.put("纸张方向", "landscape".equals(orientation) ? "横向" : "纵向");
        Element margins = WordFormattingValues.child(section, "pgMar");
        fields.put("上边距", distance(attribute(margins, "top"), DEFAULT));
        fields.put("下边距", distance(attribute(margins, "bottom"), DEFAULT));
        fields.put("左边距", distance(attribute(margins, "left"), DEFAULT));
        fields.put("右边距", distance(attribute(margins, "right"), DEFAULT));
        fields.put("装订线", distance(attribute(margins, "gutter"), "0 磅"));
        fields.put("页眉距离", distance(attribute(margins, "header"), DEFAULT));
        fields.put("页脚距离", distance(attribute(margins, "footer"), DEFAULT));
        fields.put("分栏", columns(WordFormattingValues.child(section, "cols")));
        fields.put("节起始方式", start(WordFormattingValues.value(WordFormattingValues.child(section, "type"))));
        return fields;
    }

    static WordFormattingValues.Delta compare(Map<String, String> left, Map<String, String> right) {
        if (left.equals(right)) {
            return null;
        }
        StringJoiner before = new StringJoiner("；");
        StringJoiner after = new StringJoiner("；");
        left.forEach((label, value) -> {
            String updated = right.get(label);
            if (!value.equals(updated)) {
                before.add(label + " " + value);
                after.add(label + " " + updated);
            }
        });
        return new WordFormattingValues.Delta(before.toString(), after.toString());
    }

    static String summary(Map<String, String> fields) {
        return fields.get("纸张方向") + "；纸张 " + fields.get("纸张宽度") + " × " + fields.get("纸张高度")
            + "；分栏 " + fields.get("分栏") + "；节起始方式 " + fields.get("节起始方式");
    }

    private static String columns(Element element) {
        List<String> widths = explicitColumns(element);
        String declared = attribute(element, "num");
        String count = declared.isEmpty() ? Integer.toString(Math.max(1, widths.size())) : count(declared);
        if (SINGLE_COLUMN.equals(count)) {
            return "单栏";
        }
        StringJoiner summary = new StringJoiner("，");
        summary.add(count + " 栏");
        if (WordFormattingValues.enabled(attribute(element, EQUAL_WIDTH))) {
            summary.add("等宽");
            summary.add("间距 " + distance(attribute(element, SPACE), "36 磅"));
        } else {
            summary.add("自定义宽度");
            widths.forEach(summary::add);
        }
        String separator = attribute(element, "sep");
        if (!separator.isEmpty() && WordFormattingValues.enabled(separator)) {
            summary.add("显示分隔线");
        }
        return summary.toString();
    }

    private static List<String> explicitColumns(Element element) {
        List<String> widths = new ArrayList<>();
        if (element == null) {
            return widths;
        }
        for (Node node = element.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element && "col".equals(WordMarkPart.wordName(node))) {
                if (widths.size() >= MAX_COLUMNS) {
                    throw MarkedDocxPair.tooLarge();
                }
                Element column = (Element) node;
                String width = distance(attribute(column, WIDTH), DEFAULT);
                String spacing = distance(attribute(column, SPACE), DEFAULT);
                widths.add("第 " + (widths.size() + 1) + " 栏 " + width + " / 间距 " + spacing);
            }
        }
        return widths;
    }

    private static String count(String declared) {
        try {
            return Integer.toString(Math.max(1, Integer.parseInt(declared)));
        } catch (NumberFormatException invalid) {
            return declared;
        }
    }

    private static String start(String value) {
        switch (value) {
            case "continuous": return "连续";
            case "evenPage": return "偶数页";
            case "oddPage": return "奇数页";
            case "nextColumn": return "下一栏";
            case "":
            case "nextPage": return "下一页";
            default: return value;
        }
    }

    private static String distance(String value, String fallback) {
        if (value.isEmpty()) {
            return fallback;
        }
        if (TWIPS.matcher(value).matches()) {
            return new BigDecimal(value).divide(TWIPS_PER_POINT).stripTrailingZeros().toPlainString() + " 磅";
        }
        return value;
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
