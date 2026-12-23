package com.onlyoffice.workbook.comparison.chart;

import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;

import static com.onlyoffice.workbook.xml.WorkbookRuleXml.attribute;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.child;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.children;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.setting;
import static com.onlyoffice.workbook.xml.WorkbookXmlParts.relationshipId;

/** 解析透视缓存的来源和字段字典，用实际字段名与成员值替代缓存编号。@author WangYunL */
final class WorkbookPivotCache {
    static final WorkbookPivotCache EMPTY = new WorkbookPivotCache(null);
    private static final String EMPTY_ITEM = "（空白）";
    private static final String UNAVAILABLE = "未保存来源";
    private static final String ITEM = "项目 ";
    private static final int VALUES_FIELD = -2;
    private static final String[] RANGE_FIELDS = {"groupBy", "startDate", "endDate", "startNum", "endNum", "groupInterval"};
    private static final String[] RANGE_LABELS = {"分组单位", "起始日期", "结束日期", "起始值", "结束值", "步长"};
    final String source;
    final String options;
    final String calculations;
    private final List<Element> fields;
    private final Map<Integer, List<String>> shared = new LinkedHashMap<>();

    WorkbookPivotCache(Element cache) {
        fields = children(child(cache, "cacheFields"), "cacheField");
        source = source(child(cache, "cacheSource"));
        options = "打开时刷新 · " + yesNo(setting(cache, "refreshOnLoad", false))
            + " · 可以刷新 · " + yesNo(setting(cache, "enableRefresh", true))
            + " · 保存缓存记录 · " + yesNo(setting(cache, "saveData", true));
        calculations = calculations();
    }

    String fieldName(int index) {
        if (index == VALUES_FIELD) {
            return "值";
        }
        return index >= 0 && index < fields.size() ? attribute(fields.get(index), "name", "字段 " + (index + 1))
            : "字段 " + (index + 1);
    }

    String item(int field, int index) {
        if (field < 0 || field >= fields.size()) {
            return ITEM + (index + 1);
        }
        List<String> values = shared.computeIfAbsent(field, this::readItems);
        return index >= 0 && index < values.size() ? values.get(index) : ITEM + (index + 1);
    }

    private List<String> readItems(int index) {
        Element field = fields.get(index);
        Element groups = child(child(field, "fieldGroup"), "groupItems");
        Element values = groups == null ? child(field, "sharedItems") : groups;
        List<String> result = new ArrayList<>();
        if (values != null) {
            for (Node node = values.getFirstChild(); node != null; node = node.getNextSibling()) {
                if (node instanceof Element) {
                    result.add(itemDisplay((Element) node));
                }
            }
        }
        return result;
    }

    private static String itemDisplay(Element item) {
        switch (item.getLocalName()) {
            case "m": return EMPTY_ITEM;
            case "b": return setting(item, "v", false) ? "TRUE" : "FALSE";
            default: return attribute(item, "v", EMPTY_ITEM);
        }
    }

    private static String source(Element source) {
        if (source == null) {
            return UNAVAILABLE;
        }
        String type = source.getAttribute("type");
        Element sheet = child(source, "worksheetSource");
        StringJoiner values = new StringJoiner("\n");
        values.add(sourceType(type));
        if (sheet != null) {
            String name = sheet.getAttribute("sheet");
            String ref = sheet.getAttribute("ref");
            append(values, "范围 · ", name.isEmpty() || ref.isEmpty() ? name + ref : name + "!" + ref);
            append(values, "名称或表格 · ", sheet.getAttribute("name"));
            if (!relationshipId(sheet).isEmpty()) {
                values.add("引用外部工作簿");
            }
        }
        return values.toString();
    }

    private static String sourceType(String type) {
        switch (type) {
            case "worksheet": return "工作表数据源";
            case "external": return "外部连接";
            case "consolidation": return "合并区域";
            case "scenario": return "方案";
            default: return type.isEmpty() ? UNAVAILABLE : type;
        }
    }

    private String calculations() {
        StringJoiner values = new StringJoiner("\n").setEmptyValue("无区间分组或计算字段");
        for (int i = 0; i < fields.size(); i++) {
            Element field = fields.get(i);
            StringJoiner details = new StringJoiner(" · ");
            append(details, "公式 · ", field.getAttribute("formula"));
            Element range = child(child(field, "fieldGroup"), "rangePr");
            if (range != null) {
                describeRange(details, range);
            }
            if (details.length() > 0) {
                values.add(fieldName(i) + " · " + details);
            }
        }
        return values.toString();
    }

    private static void describeRange(StringJoiner details, Element range) {
        for (int i = 0; i < RANGE_FIELDS.length; i++) {
            String key = RANGE_FIELDS[i];
            append(details, RANGE_LABELS[i] + " · ", range.getAttribute(key));
        }
        details.add("自动起点 · " + yesNo(setting(range, "autoStart", true)));
        details.add("自动终点 · " + yesNo(setting(range, "autoEnd", true)));
    }

    static void append(StringJoiner output, String title, String value) {
        if (value != null && !value.isEmpty()) {
            output.add(title + value);
        }
    }

    static int index(String value, int fallback) {
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException invalid) {
            return fallback;
        }
    }

    static String yesNo(boolean condition) {
        return condition ? "是" : "否";
    }
}
