package com.onlyoffice.workbook.comparison.chart;

import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;
import java.util.TreeMap;
import java.util.TreeSet;

import static com.onlyoffice.workbook.comparison.chart.WorkbookPivotCache.append;
import static com.onlyoffice.workbook.comparison.chart.WorkbookPivotCache.index;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.attribute;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.child;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.children;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.setting;

/** 比较透视表保存的报表筛选、隐藏成员与条件筛选。@author WangYunL */
final class WorkbookPivotFilters {
    private static final String[] AXES = {"rowFields", "colFields"};
    private static final String[] SKIPPED_ATTRIBUTES = {"count", "colId", "ref"};
    private static final String FILTERS = "filters";
    private static final String CUSTOM_FILTERS = "customFilters";
    private static final String FIELD = "field";
    private static final String ITEMS = "items";
    private static final String ITEM = "item";
    private static final String FILTER_COLUMN = "filterColumn";
    private static final int MAX_DEPTH = 6;
    private final Element definition;
    private final WorkbookPivotCache cache;
    private final List<Element> fields;
    private final List<Element> measures;
    private final List<Element> pages;

    WorkbookPivotFilters(Element definition, WorkbookPivotCache cache, List<Element> fields, List<Element> measures) {
        this.definition = definition;
        this.cache = cache;
        this.fields = fields;
        this.measures = measures;
        pages = children(child(definition, "pageFields"), "pageField");
    }

    String pageFields() {
        StringJoiner output = new StringJoiner("\n").setEmptyValue("无报表筛选字段");
        for (Element page : pages) {
            int field = index(page.getAttribute("fld"), -1);
            StringJoiner details = new StringJoiner(" · ");
            details.add(cache.fieldName(field));
            append(details, "标题 · ", page.getAttribute("cap"));
            if (page.hasAttribute("item")) {
                int item = index(page.getAttribute("item"), -1);
                details.add("已选项目 · " + itemName(field, item));
            }
            output.add(details.toString());
        }
        return output.toString();
    }

    private String itemName(int field, int item) {
        return item < 0 ? "全部" : cache.item(field, item);
    }

    String conditions() {
        StringJoiner output = new StringJoiner("\n").setEmptyValue("无筛选条件");
        manualFilters(output);
        List<Element> filters = children(child(definition, FILTERS), "filter");
        filters.sort(Comparator.comparingInt(filter -> index(filter.getAttribute("evalOrder"), 0)));
        for (Element filter : filters) {
            output.add(advancedFilter(filter));
        }
        return output.toString();
    }

    private void manualFilters(StringJoiner output) {
        Set<Integer> active = new LinkedHashSet<>();
        for (String axis : AXES) {
            for (Element entry : children(child(definition, axis), FIELD)) {
                active.add(index(entry.getAttribute("x"), -1));
            }
        }
        for (Element page : pages) {
            active.add(index(page.getAttribute("fld"), -1));
        }
        for (int field : active) {
            if (field >= 0 && field < fields.size()) {
                Set<String> hidden = hiddenItems(field);
                if (!hidden.isEmpty()) {
                    output.add(cache.fieldName(field) + " · 隐藏项目 · " + String.join("、", hidden));
                }
            }
        }
    }

    private Set<String> hiddenItems(int field) {
        Set<String> hidden = new TreeSet<>();
        for (Element item : children(child(fields.get(field), ITEMS), ITEM)) {
            int index = index(item.getAttribute("x"), -1);
            if (index >= 0 && setting(item, "h", false)) {
                hidden.add(cache.item(field, index));
            }
        }
        return hidden;
    }

    /** 筛选采用实际字段和条件，忽略筛选标识及容器地址。@author WangYunL */
    private String advancedFilter(Element filter) {
        String field = cache.fieldName(index(filter.getAttribute("fld"), -1));
        StringJoiner details = new StringJoiner(" · ");
        details.add(field);
        append(details, "类型 · ", filterType(filter.getAttribute("type")));
        append(details, "条件值 · ", filter.getAttribute("stringValue1"));
        append(details, "另一条件值 · ", filter.getAttribute("stringValue2"));
        int measure = index(filter.getAttribute("iMeasureFld"), -1);
        if (measure >= 0 && measure < measures.size()) {
            Element value = measures.get(measure);
            String fallback = cache.fieldName(index(value.getAttribute("fld"), -1));
            details.add("对照汇总值 · " + attribute(value, "name", fallback));
        }
        Element auto = child(filter, "autoFilter");
        for (Element column : children(auto, FILTER_COLUMN)) {
            for (Node node = column.getFirstChild(); node != null; node = node.getNextSibling()) {
                if (node instanceof Element) {
                    details.add(criteria((Element) node, 0));
                }
            }
        }
        return details.toString();
    }

    private static String criteria(Element element, int depth) {
        String part = element.getLocalName();
        StringJoiner values = new StringJoiner(" · ");
        attributes(element).forEach((key, value) -> values.add(criteriaLabel(key) + " " + value));
        List<String> children = new ArrayList<>();
        if (depth < MAX_DEPTH) {
            for (Node node = element.getFirstChild(); node != null; node = node.getNextSibling()) {
                if (node instanceof Element) {
                    children.add(criteria((Element) node, depth + 1));
                }
            }
        }
        if (FILTERS.equals(part) || CUSTOM_FILTERS.equals(part)) {
            Collections.sort(children);
        }
        children.forEach(values::add);
        return values.length() == 0 ? criteriaLabel(part) : criteriaLabel(part) + "（" + values + "）";
    }

    private static Map<String, String> attributes(Element element) {
        Map<String, String> values = new TreeMap<>();
        NamedNodeMap attributes = element.getAttributes();
        for (int i = 0; i < attributes.getLength(); i++) {
            Node item = attributes.item(i);
            String namespace = item.getNamespaceURI();
            boolean local = namespace == null || namespace.isEmpty();
            if (local && comparable(item.getNodeName())) {
                values.put(item.getNodeName(), item.getNodeValue());
            }
        }
        return values;
    }

    private static boolean comparable(String name) {
        for (String skipped : SKIPPED_ATTRIBUTES) {
            if (skipped.equals(name)) {
                return false;
            }
        }
        return true;
    }

    private static String criteriaLabel(String value) {
        switch (value) {
            case FILTERS: return "列表筛选";
            case CUSTOM_FILTERS: return "自定义筛选";
            case "filter": return "选项";
            case "customFilter": return "条件";
            case "dynamicFilter": return "动态筛选";
            case "dateGroupItem": return "日期分组";
            case "top10": return "前后若干项";
            case "operator": return "运算符";
            case "val": return "值";
            default: return value;
        }
    }

    private static String filterType(String type) {
        switch (type) {
            case "captionEqual": return "标签等于";
            case "captionNotEqual": return "标签不等于";
            case "captionBeginsWith": return "标签开头";
            case "captionEndsWith": return "标签结尾";
            case "captionContains": return "标签包含";
            case "valueEqual": return "值等于";
            case "valueGreaterThan": return "值大于";
            case "valueLessThan": return "值小于";
            case "count": return "前后若干项";
            case "percent": return "前后百分比";
            case "sum": return "累计值筛选";
            default: return type;
        }
    }
}
