package com.onlyoffice.workbook.comparison.chart;

import com.onlyoffice.workbook.xml.WorkbookRuleXml;

import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.StringJoiner;
import java.util.TreeMap;

import static com.onlyoffice.workbook.xml.WorkbookRuleXml.normalizeFormula;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.text;

/** 从 ChartML 提取图表条件、系列引用和显示设置，避开关系编号与派生数据缓存。@author WangYunL */
final class WorkbookChartDefinition {
    private static final String VAL = "val";
    private static final String AXIS_ID = "axId";
    private static final String SERIES = "ser";
    private static final String TX = "tx";
    private static final String TITLE = "title";
    private static final String LABELS = "dLbls";
    private static final String POINT = "pt";
    private static final String BAR = "bar";
    private static final String NO_FILL = "无填充";
    private static final String[] SOURCES = {"cat", "val", "xVal", "yVal", "bubbleSize"};
    private static final String[] SOURCE_LABELS = {"类别", "数值", "横坐标", "纵坐标", "气泡大小"};
    private static final String[] DISPLAY_FIELDS = {"showVal", "showCatName", "showSerName", "showPercent", "showLegendKey", "dLblPos"};
    private static final String[] DISPLAY_LABELS = {"显示数值", "显示类别", "显示系列名称", "显示百分比", "显示图例标识", "标签位置"};
    final String title;
    final String seriesKey;
    final Map<String, String> fields = new LinkedHashMap<>();

    WorkbookChartDefinition(Element space) {
        Element chart = child(space, "chart");
        Element plot = child(chart, "plotArea");
        title = title(chart);
        List<Element> types = chartTypes(plot);
        StringJoiner typeValues = new StringJoiner("\n").setEmptyValue("未知图表类型");
        StringJoiner axes = new StringJoiner("\n").setEmptyValue("无坐标轴");
        Map<String, String> axisRoles = axes(plot, axes);
        List<Series> series = new ArrayList<>();
        for (Element type : types) {
            String name = typeName(type);
            typeValues.add(typeSummary(type, name, axisRoles));
            appendSeries(type, name, series);
        }
        series.sort(Comparator.comparingInt(item -> item.order));
        StringJoiner data = new StringJoiner("\n").setEmptyValue("无数据系列");
        StringJoiner seriesStyles = new StringJoiner("\n");
        for (int i = 0; i < series.size(); i++) {
            Series item = series.get(i);
            data.add("第 " + (i + 1) + " 系列 · " + item.data);
            if (!item.display.isEmpty()) {
                seriesStyles.add("第 " + (i + 1) + " 系列 · " + item.display);
            }
        }
        seriesKey = series.stream().anyMatch(item -> item.hasData) ? data.toString() : "";
        fields.put("标题", title.isEmpty() ? "未设置标题" : title);
        fields.put("图表类型", typeValues.toString());
        fields.put("数据系列", data.toString());
        fields.put("坐标轴", axes.toString());
        fields.put("图例和显示", display(space, chart, plot, types, seriesStyles.toString()));
    }

    private static List<Element> chartTypes(Element plot) {
        List<Element> result = new ArrayList<>();
        for (Node node = first(plot); node != null; node = node.getNextSibling()) {
            if (node instanceof Element && node.getLocalName() != null && node.getLocalName().endsWith("Chart")) {
                result.add((Element) node);
            }
        }
        return result;
    }

    private static String typeSummary(Element type, String name, Map<String, String> axisRoles) {
        StringJoiner description = new StringJoiner(" · ");
        description.add(name);
        if (type.hasChildNodes()) {
            append(description, "分组 · ", grouping(value(type, "grouping")));
            append(description, "散点样式 · ", value(type, "scatterStyle"));
            append(description, "雷达样式 · ", value(type, "radarStyle"));
            append(description, "环内径 · ", value(type, "holeSize"));
            for (Node node = type.getFirstChild(); node != null; node = node.getNextSibling()) {
                if (node instanceof Element && AXIS_ID.equals(node.getLocalName())) {
                    append(description, "绑定 · ", axisRoles.get(((Element) node).getAttribute(VAL)));
                }
            }
        }
        return description.toString();
    }

    private static void appendSeries(Element chart, String type, List<Series> output) {
        for (Node node = chart.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (!(node instanceof Element) || !SERIES.equals(node.getLocalName())) {
                continue;
            }
            Element series = (Element) node;
            StringJoiner data = new StringJoiner(" · ");
            data.add(type);
            append(data, "名称 · ", source(child(series, TX)));
            boolean hasData = false;
            for (int i = 0; i < SOURCES.length; i++) {
                String value = source(child(series, SOURCES[i]));
                if (!value.isEmpty()) {
                    data.add(SOURCE_LABELS[i] + " · " + value);
                    hasData = true;
                }
            }
            StringJoiner display = new StringJoiner(" · ");
            append(display, "颜色 · ", color(series));
            append(display, "标签 · ", labelSettings(child(series, LABELS)));
            output.add(new Series(number(value(series, "order"), output.size()), data.toString(), display.toString(), hasData));
        }
    }

    /** 引用系列核对取数地址，直接存放在图表中的常量点则保存其值。@author WangYunL */
    private static String source(Element root) {
        for (Node node = first(root); node != null; node = node.getNextSibling()) {
            if (!(node instanceof Element)) {
                continue;
            }
            Element item = (Element) node;
            switch (item.getLocalName()) {
                case "numRef":
                case "strRef":
                case "multiLvlStrRef":
                    return normalizeFormula(text(child(item, "f")));
                case "numLit":
                case "strLit":
                    return literal(item);
                case "v":
                    return text(item);
                default:
                    break;
            }
        }
        return "";
    }

    private static String literal(Element parent) {
        Map<Integer, String> points = new TreeMap<>();
        for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element && POINT.equals(node.getLocalName())) {
                Element point = (Element) node;
                points.put(number(point.getAttribute("idx"), points.size()), text(child(point, "v")));
            }
        }
        StringJoiner values = new StringJoiner("、");
        points.forEach((index, value) -> values.add(index + 1 + "=" + value));
        return "内嵌数据 [" + values + "]";
    }

    private static Map<String, String> axes(Element plot, StringJoiner output) {
        Map<String, String> roles = new LinkedHashMap<>();
        Map<String, Integer> roleCounts = new LinkedHashMap<>();
        for (Node node = first(plot); node != null; node = node.getNextSibling()) {
            if (!(node instanceof Element)) {
                continue;
            }
            Element axis = (Element) node;
            String role = axisRole(axis);
            if (role.isEmpty()) {
                continue;
            }
            int occurrence = roleCounts.merge(role, 1, Integer::sum);
            String name = occurrence == 1 ? role : role + " " + occurrence;
            String id = value(axis, AXIS_ID);
            roles.put(id, name);
            output.add(axisDetails(axis, name));
        }
        return roles;
    }

    private static String axisDetails(Element axis, String name) {
        StringJoiner values = new StringJoiner(" · ");
        values.add(name);
        append(values, "标题 · ", title(axis));
        Element scaling = child(axis, "scaling");
        append(values, "下限 · ", value(scaling, "min"));
        append(values, "上限 · ", value(scaling, "max"));
        append(values, "方向 · ", value(scaling, "orientation"));
        append(values, "对数底数 · ", value(scaling, "logBase"));
        append(values, "主要单位 · ", value(axis, "majorUnit"));
        append(values, "次要单位 · ", value(axis, "minorUnit"));
        append(values, "隐藏 · ", flag(value(axis, "delete")));
        Element format = child(axis, "numFmt");
        if (format != null) {
            append(values, "数字格式 · ", format.getAttribute("formatCode"));
        }
        return values.toString();
    }

    private static String axisRole(Element axis) {
        String kind;
        switch (axis.getLocalName()) {
            case "catAx": kind = "类别轴"; break;
            case "valAx": kind = "数值轴"; break;
            case "dateAx": kind = "日期轴"; break;
            case "serAx": kind = "系列轴"; break;
            default: return "";
        }
        String side = position(value(axis, "axPos"));
        return side.isEmpty() ? kind : kind + "（" + side + "）";
    }

    private static String display(Element space, Element chart, Element plot, List<Element> types, String seriesStyles) {
        StringJoiner values = new StringJoiner("\n");
        Element legend = child(chart, "legend");
        values.add(legend == null ? "图例 · 隐藏" : "图例 · 显示 " + position(value(legend, "legendPos")));
        append(values, "图表样式 · ", value(space, "style"));
        append(values, "图表填充 · ", color(space));
        append(values, "绘图区填充 · ", color(plot));
        append(values, "仅绘制可见数据 · ", flag(value(chart, "plotVisOnly")));
        append(values, "空值显示 · ", value(chart, "dispBlanksAs"));
        for (Element type : types) {
            append(values, typeName(type) + "标签 · ", labelSettings(child(type, LABELS)));
        }
        if (!seriesStyles.isEmpty()) {
            values.add(seriesStyles);
        }
        return values.toString();
    }

    private static String labelSettings(Element labels) {
        StringJoiner values = new StringJoiner(" · ");
        for (int i = 0; i < DISPLAY_FIELDS.length; i++) {
            String value = value(labels, DISPLAY_FIELDS[i]);
            append(values, DISPLAY_LABELS[i] + " · ", i == DISPLAY_FIELDS.length - 1 ? value : flag(value));
        }
        return values.toString();
    }

    private static String color(Element owner) {
        Element style = child(owner, "spPr");
        for (Node fill = first(style); fill != null; fill = fill.getNextSibling()) {
            if (!(fill instanceof Element)) {
                continue;
            }
            switch (fill.getLocalName()) {
                case "noFill":
                    return NO_FILL;
                case "solidFill":
                    for (Node item = fill.getFirstChild(); item != null; item = item.getNextSibling()) {
                        if (item instanceof Element) {
                            Element color = (Element) item;
                            String value = color.getAttribute(VAL);
                            return "srgbClr".equals(item.getLocalName()) ? "#" + value.toUpperCase(Locale.ROOT) : value;
                        }
                    }
                    break;
                default:
                    break;
            }
        }
        return "";
    }

    private static String title(Element owner) {
        Element title = child(owner, TITLE);
        Element tx = child(title, TX);
        Element rich = child(tx, "rich");
        if (rich != null) {
            StringJoiner paragraphs = new StringJoiner("\n");
            for (Node node = rich.getFirstChild(); node != null; node = node.getNextSibling()) {
                if ("p".equals(node.getLocalName())) {
                    StringBuilder line = new StringBuilder();
                    for (Node run = node.getFirstChild(); run != null; run = run.getNextSibling()) {
                        if ("br".equals(run.getLocalName())) {
                            line.append('\n');
                        } else {
                            line.append(text(child(run, "t")));
                        }
                    }
                    paragraphs.add(line);
                }
            }
            return paragraphs.toString().trim();
        }
        return source(tx);
    }

    private static String typeName(Element type) {
        String kind = type.getLocalName();
        switch (kind) {
            case "barChart":
                return BAR.equals(value(type, "barDir")) ? "条形图" : "柱形图";
            case "bar3DChart":
                return BAR.equals(value(type, "barDir")) ? "三维条形图" : "三维柱形图";
            case "lineChart": return "折线图";
            case "line3DChart": return "三维折线图";
            case "areaChart": return "面积图";
            case "area3DChart": return "三维面积图";
            case "pieChart": return "饼图";
            case "pie3DChart": return "三维饼图";
            case "ofPieChart": return "复合饼图";
            case "doughnutChart": return "圆环图";
            case "scatterChart": return "散点图";
            case "bubbleChart": return "气泡图";
            case "radarChart": return "雷达图";
            case "stockChart": return "股价图";
            case "surfaceChart": return "曲面图";
            case "surface3DChart": return "三维曲面图";
            default: return kind;
        }
    }

    private static String grouping(String value) {
        switch (value) {
            case "clustered": return "簇状";
            case "stacked": return "堆积";
            case "percentStacked": return "百分比堆积";
            case "standard": return "标准";
            default: return value;
        }
    }

    private static String position(String value) {
        switch (value) {
            case "l": return "左侧";
            case "r": return "右侧";
            case "t": return "顶部";
            case "b": return "底部";
            case "tr": return "右上角";
            default: return value;
        }
    }

    private static String flag(String value) {
        if (value.isEmpty()) {
            return "";
        }
        return "1".equals(value) || Boolean.parseBoolean(value) ? "是" : "否";
    }

    private static int number(String value, int fallback) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException invalid) {
            return fallback;
        }
    }

    private static String value(Node parent, String name) {
        Element element = child(parent, name);
        return element == null ? "" : element.getAttribute(VAL);
    }

    private static void append(StringJoiner output, String key, String value) {
        if (value != null && !value.isEmpty()) {
            output.add(key + value);
        }
    }

    private static Node first(Node parent) {
        return parent == null ? null : parent.getFirstChild();
    }

    private static Element child(Node parent, String name) {
        return parent == null || parent.getNamespaceURI() == null ? null : WorkbookRuleXml.child(parent, parent.getNamespaceURI(), name);
    }

    /** 图例使用保存的系列顺序，配色和标签独立于取数配置。@author WangYunL */
    private static final class Series {
        final int order;
        final String data;
        final String display;
        final boolean hasData;

        Series(int order, String data, String display, boolean hasData) {
            this.order = order;
            this.data = data;
            this.display = display;
            this.hasData = hasData;
        }
    }
}
