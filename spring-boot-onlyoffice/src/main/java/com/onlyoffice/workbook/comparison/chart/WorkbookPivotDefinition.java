package com.onlyoffice.workbook.comparison.chart;

import org.apache.poi.ss.usermodel.BuiltinFormats;
import org.apache.poi.xssf.model.StylesTable;
import org.w3c.dom.Element;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;

import static com.onlyoffice.workbook.comparison.chart.WorkbookPivotCache.append;
import static com.onlyoffice.workbook.comparison.chart.WorkbookPivotCache.index;
import static com.onlyoffice.workbook.comparison.chart.WorkbookPivotCache.yesNo;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.attribute;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.child;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.children;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.setting;

/** 将已保存的透视字段、汇总与布局归一成可读配置。@author WangYunL */
final class WorkbookPivotDefinition {
    private static final String NONE = "无";
    private static final String NORMAL = "normal";
    private static final String MANUAL = "manual";
    private static final String DIFFERENCE = "difference";
    private static final String PERCENT = "percent";
    private static final String PERCENT_DIFF = "percentDiff";
    private static final String RUN_TOTAL = "runTotal";
    private static final String FIELD = "field";
    private static final String COMPACT = "compact";
    private static final int PREVIOUS_ITEM = 1048828;
    private static final int NEXT_ITEM = 1048829;
    private static final int MAX_FORMAT_INDEX = 65535;
    final Map<String, String> fields = new LinkedHashMap<>();
    private final WorkbookPivotCache cache;
    private final List<Element> pivotFields;
    private final StylesTable styles;

    WorkbookPivotDefinition(Element definition, WorkbookPivotCache cache, StylesTable styles) {
        this.cache = cache;
        this.styles = styles;
        pivotFields = children(child(definition, "pivotFields"), "pivotField");
        List<Element> values = children(child(definition, "dataFields"), "dataField");
        fields.put("数据源", cache.source);
        fields.put("行字段", axis(child(definition, "rowFields")));
        fields.put("列字段", axis(child(definition, "colFields")));
        fields.put("汇总值", values(values));
        WorkbookPivotFilters filters = new WorkbookPivotFilters(definition, cache, pivotFields, values);
        fields.put("报表筛选", filters.pageFields());
        fields.put("筛选条件", filters.conditions());
        fields.put("布局和样式", layout(definition));
        fields.put("分组与计算字段", cache.calculations);
        fields.put("缓存设置", cache.options);
    }

    private String axis(Element axis) {
        StringJoiner result = new StringJoiner("\n").setEmptyValue(NONE);
        for (Element entry : children(axis, FIELD)) {
            int field = index(entry.getAttribute("x"), -1);
            StringJoiner details = new StringJoiner(" · ");
            details.add(cache.fieldName(field));
            if (field >= 0 && field < pivotFields.size()) {
                describeAxis(details, pivotFields.get(field));
            }
            result.add(details.toString());
        }
        return result.toString();
    }

    private static void describeAxis(StringJoiner output, Element field) {
        append(output, "标题 · ", field.getAttribute("name"));
        String sort = attribute(field, "sortType", MANUAL);
        if (!MANUAL.equals(sort)) {
            output.add("排序 · " + sorting(sort));
        }
        output.add("默认小计 · " + yesNo(setting(field, "defaultSubtotal", true)));
        output.add("显示无数据项目 · " + yesNo(setting(field, "showAll", true)));
    }

    private String values(List<Element> items) {
        StringJoiner result = new StringJoiner("\n").setEmptyValue(NONE);
        for (Element item : items) {
            String field = cache.fieldName(index(item.getAttribute("fld"), -1));
            String name = attribute(item, "name", field);
            StringJoiner details = new StringJoiner(" · ");
            details.add(name);
            if (!name.equals(field)) {
                details.add("来源字段 " + field);
            }
            details.add("汇总 · " + subtotal(attribute(item, "subtotal", "sum")));
            appendCalculation(details, item);
            details.add("数字格式 · " + format(item.getAttribute("numFmtId")));
            result.add(details.toString());
        }
        return result.toString();
    }

    private void appendCalculation(StringJoiner details, Element item) {
        String mode = attribute(item, "showDataAs", NORMAL);
        if (NORMAL.equals(mode)) {
            return;
        }
        details.add("显示为 · " + display(mode));
        boolean useItem = DIFFERENCE.equals(mode) || PERCENT.equals(mode) || PERCENT_DIFF.equals(mode);
        if (useItem || RUN_TOTAL.equals(mode)) {
            int field = index(item.getAttribute("baseField"), 0);
            details.add("基准字段 · " + cache.fieldName(field));
            if (useItem) {
                details.add("基准项目 · " + baseItem(field, index(item.getAttribute("baseItem"), 0)));
            }
        }
    }

    private String baseItem(int field, int item) {
        switch (item) {
            case PREVIOUS_ITEM: return "上一项";
            case NEXT_ITEM: return "下一项";
            default: return cache.item(field, item);
        }
    }

    private String format(String raw) {
        int number = index(raw, 0);
        if (number >= 0 && number <= MAX_FORMAT_INDEX) {
            String code = styles.getNumberFormatAt((short) number);
            if (code != null) {
                return code;
            }
            String builtin = BuiltinFormats.getBuiltinFormat(number);
            if (builtin != null) {
                return builtin;
            }
        }
        return "格式编号 " + number;
    }

    private static String layout(Element definition) {
        StringJoiner result = new StringJoiner("\n");
        result.add("布局 · " + layoutMode(definition));
        result.add("行总计 · " + yesNo(setting(definition, "rowGrandTotals", true)));
        result.add("列总计 · " + yesNo(setting(definition, "colGrandTotals", true)));
        result.add("显示表头 · " + yesNo(setting(definition, "showHeaders", true)));
        result.add("值所在轴 · " + (setting(definition, "dataOnRows", false) ? "行" : "列"));
        Element options = child(definition, "pivotTableStyleInfo");
        if (options != null) {
            append(result, "样式 · ", options.getAttribute("name"));
            result.add("行条带 · " + yesNo(setting(options, "showRowStripes", false)));
            result.add("列条带 · " + yesNo(setting(options, "showColStripes", false)));
            result.add("强调行标题 · " + yesNo(setting(options, "showRowHeaders", false)));
            result.add("强调列标题 · " + yesNo(setting(options, "showColHeaders", false)));
        }
        return result.toString();
    }

    private static String layoutMode(Element definition) {
        if (setting(definition, COMPACT, true)) {
            return "紧凑";
        }
        return setting(definition, "outline", false) ? "大纲" : "表格";
    }

    private static String sorting(String mode) {
        switch (mode) {
            case "ascending": return "升序";
            case "descending": return "降序";
            default: return mode;
        }
    }

    private static String subtotal(String mode) {
        switch (mode) {
            case "sum": return "求和";
            case "count": return "计数";
            case "countNums": return "数值计数";
            case "average": return "平均值";
            case "min": return "最小值";
            case "max": return "最大值";
            case "product": return "乘积";
            case "stdDev": return "标准差";
            case "stdDevp": return "总体标准差";
            case "var": return "方差";
            case "varp": return "总体方差";
            default: return mode;
        }
    }

    private static String display(String mode) {
        switch (mode) {
            case DIFFERENCE: return "差值";
            case PERCENT: return "占基准项百分比";
            case PERCENT_DIFF: return "差异百分比";
            case RUN_TOTAL: return "累计";
            case "percentOfRow": return "行汇总百分比";
            case "percentOfCol": return "列汇总百分比";
            case "percentOfTotal": return "总计百分比";
            case "index": return "指数";
            default: return mode;
        }
    }
}
