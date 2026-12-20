package com.onlyoffice.document;

import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTWorksheet;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;
import java.util.function.Function;

import static com.onlyoffice.document.WorkbookRuleXml.X14;
import static com.onlyoffice.document.WorkbookRuleXml.XLSX;
import static com.onlyoffice.document.WorkbookRuleXml.XM;
import static com.onlyoffice.document.WorkbookRuleXml.attribute;
import static com.onlyoffice.document.WorkbookRuleXml.child;
import static com.onlyoffice.document.WorkbookRuleXml.enabled;
import static com.onlyoffice.document.WorkbookRuleXml.firstCell;
import static com.onlyoffice.document.WorkbookRuleXml.named;
import static com.onlyoffice.document.WorkbookRuleXml.normalizeFormula;
import static com.onlyoffice.document.WorkbookRuleXml.ranges;
import static com.onlyoffice.document.WorkbookRuleXml.text;

/** 读取普通和 Office 扩展的数据验证声明，保留范围及用户可核对的设置。@author WangYunL */
final class WorkbookDataValidationReader {
    private static final String MC = "http://schemas.openxmlformats.org/markup-compatibility/2006";
    private static final String X12AC = "http://schemas.microsoft.com/office/spreadsheetml/2011/1/ac";
    private static final String RULE_GROUP = "dataValidations";
    private static final String RULE_ITEM = "dataValidation";
    private static final String EXTENSION = "ext";
    private static final String LIST = "list";
    private static final String CUSTOM = "custom";
    private static final String NONE = "none";
    private static final String BETWEEN = "between";
    private static final String NOT_BETWEEN = "notBetween";
    private static final String STOP = "stop";
    private static final String WARNING = "warning";
    private static final String INFORMATION = "information";
    private static final String NO_CONTROL = "noControl";
    private static final String NO_DROPDOWN_ARROW = "下拉箭头 · 隐藏";
    private static final String WITH_DROPDOWN_ARROW = "下拉箭头 · 显示";
    private static final String OPERAND = "条件 · ";
    private static final String LOWER = "第一条件值 · ";
    private static final String UPPER = "第二条件值 · ";
    private static final String ERROR_MODE = "错误级别 · ";
    private static final String IME = "输入法模式 · ";
    private static final String QUOTE = "\"";
    private static final Pattern NUMBER = Pattern.compile("[+-]?(?:\\d+(?:\\.\\d*)?|\\.\\d+)(?:[Ee][+-]?\\d+)?");
    final List<Rule> rules = new ArrayList<>();
    boolean promptsDisabled;

    private WorkbookDataValidationReader() {
    }

    static WorkbookDataValidationReader read(XSSFSheet sheet) {
        WorkbookDataValidationReader output = new WorkbookDataValidationReader();
        CTWorksheet source = sheet.getCTWorksheet();
        if (source.isSetDataValidations()) {
            output.readGroup((Element) source.getDataValidations().getDomNode(), XLSX);
        }
        if (source.isSetExtLst()) {
            Node extensions = source.getExtLst().getDomNode();
            for (Node extension = extensions.getFirstChild(); extension != null; extension = extension.getNextSibling()) {
                if (named(extension, XLSX, EXTENSION)) {
                    output.readGroup(child(extension, X14, RULE_GROUP), X14);
                }
            }
        }
        return output;
    }

    private void readGroup(Element group, String namespace) {
        if (group == null) {
            return;
        }
        promptsDisabled |= enabled(group, "disablePrompts");
        for (Node node = group.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (named(node, namespace, RULE_ITEM)) {
                Rule rule = readRule((Element) node, namespace);
                if (rule != null) {
                    rules.add(rule);
                }
            }
        }
    }

    private static Rule readRule(Element rule, String namespace) {
        String scope = X14.equals(namespace) ? text(child(rule, XM, "sqref")) : rule.getAttribute("sqref");
        List<String> ranges = ranges(scope);
        if (ranges.isEmpty()) {
            return null;
        }
        String type = attribute(rule, "type", NONE);
        Element alternate = child(rule, MC, "AlternateContent");
        String formula1 = formula(rule, alternate, namespace, "formula1");
        String formula2 = formula(rule, alternate, namespace, "formula2");
        String inline = text(child(child(alternate, MC, "Choice"), X12AC, LIST));
        List<String> settings = settings(rule, type, inline, formula1, formula2);
        boolean formulaReference = !constant(formula1) || !constant(formula2);
        boolean fixedAnchor = !NONE.equals(type) && inline.isEmpty() && formulaReference;
        String operator = attribute(rule, "operator", BETWEEN);
        Function<WorkbookValidationListSources, WorkbookValidationValueRule> valueRule =
            source -> WorkbookValidationValueRule.from(type, operator, formula1, formula2, inline, source);
        return new Rule(ranges, fixedAnchor, settings, typeLabel(type), !NONE.equals(type), valueRule);
    }

    private static List<String> settings(Element rule, String type, String inline, String formula1, String formula2) {
        List<String> items = new ArrayList<>();
        items.add("类型 · " + typeLabel(type));
        constraints(items, rule, type, inline, formula1, formula2);
        items.add("允许空值 · " + yesNo(enabled(rule, "allowBlank")));
        boolean input = enabled(rule, "showInputMessage");
        boolean error = enabled(rule, "showErrorMessage");
        items.add("输入提示 · " + onOff(input));
        append(items, "提示标题 · ", rule.getAttribute("promptTitle"));
        append(items, "提示内容 · ", rule.getAttribute("prompt"));
        items.add("错误提示 · " + onOff(error));
        String style = attribute(rule, "errorStyle", STOP);
        if (error || !STOP.equals(style)) {
            items.add(ERROR_MODE + errorLabel(style));
        }
        append(items, "错误标题 · ", rule.getAttribute("errorTitle"));
        append(items, "错误内容 · ", rule.getAttribute("error"));
        String ime = attribute(rule, "imeMode", NO_CONTROL);
        if (!NO_CONTROL.equals(ime)) {
            items.add(IME + ime);
        }
        return items;
    }

    private static void constraints(List<String> items, Element rule, String type, String inline, String formula1, String formula2) {
        switch (type) {
            case LIST:
                if (!inline.isEmpty() || quoted(formula1)) {
                    String options = inline.isEmpty() ? formula1.substring(1, formula1.length() - 1) : inline;
                    items.add("下拉选项 · " + options);
                } else {
                    items.add("选项来源 · " + formula1);
                }
                items.add(enabled(rule, "showDropDown") ? NO_DROPDOWN_ARROW : WITH_DROPDOWN_ARROW);
                break;
            case CUSTOM:
                items.add("验证公式 · " + formula1);
                break;
            case NONE:
                break;
            default:
                String operator = attribute(rule, "operator", BETWEEN);
                items.add(OPERAND + comparisonLabel(operator));
                items.add(LOWER + formula1);
                if (BETWEEN.equals(operator) || NOT_BETWEEN.equals(operator)) {
                    items.add(UPPER + formula2);
                }
        }
    }

    private static String formula(Node rule, Node alternate, String namespace, String local) {
        Element node = child(rule, namespace, local);
        if (node == null) {
            node = child(child(alternate, MC, "Fallback"), namespace, local);
        }
        Element wrapped = child(node, XM, "f");
        return normalizeFormula(text(wrapped == null ? node : wrapped));
    }

    private static boolean constant(String value) {
        return value.isEmpty() || quoted(value) || NUMBER.matcher(value).matches();
    }

    private static boolean quoted(String value) {
        return value.length() > 1 && value.startsWith(QUOTE) && value.endsWith(QUOTE);
    }

    private static String typeLabel(String type) {
        switch (type) {
            case NONE: return "任意值";
            case LIST: return "下拉列表";
            case CUSTOM: return "自定义公式";
            case "whole": return "整数";
            case "decimal": return "小数";
            case "date": return "日期";
            case "time": return "时间";
            case "textLength": return "文本长度";
            default: return type;
        }
    }

    private static String comparisonLabel(String operator) {
        switch (operator) {
            case BETWEEN: return "介于";
            case NOT_BETWEEN: return "不介于";
            case "equal": return "等于";
            case "notEqual": return "不等于";
            case "greaterThan": return "大于";
            case "greaterThanOrEqual": return "大于或等于";
            case "lessThan": return "小于";
            case "lessThanOrEqual": return "小于或等于";
            default: return operator;
        }
    }

    private static String errorLabel(String style) {
        switch (style) {
            case STOP: return "停止";
            case WARNING: return "警告";
            case INFORMATION: return "信息";
            default: return style;
        }
    }

    private static String yesNo(boolean value) {
        return value ? "是" : "否";
    }

    private static String onOff(boolean value) {
        return value ? "开启" : "关闭";
    }

    private static void append(List<String> settings, String label, String value) {
        if (!value.isEmpty()) {
            settings.add(label + value);
        }
    }

    /** 几何范围独立于规则来源，带引用的公式额外保留原首格作为公式基准。@author WangYunL */
    static final class Rule {
        final String address;
        final String type;
        final boolean restrictsValues;
        final Function<WorkbookValidationListSources, WorkbookValidationValueRule> valueRule;
        final List<String> scope;
        final List<String> settings;
        final List<String> fingerprint;

        Rule(List<String> ranges, boolean fixedAnchor, List<String> settings, String type, boolean restrictsValues,
             Function<WorkbookValidationListSources, WorkbookValidationValueRule> valueRule) {
            address = String.join(" ", ranges);
            this.type = type;
            this.restrictsValues = restrictsValues;
            this.valueRule = valueRule;
            scope = new ArrayList<>(ranges);
            Collections.sort(scope);
            this.settings = settings;
            fingerprint = fixedAnchor ? new ArrayList<>(settings) : settings;
            if (fixedAnchor) {
                fingerprint.add("@" + firstCell(ranges.get(0)));
            }
        }

        WorkbookComparisonCell cell() {
            return WorkbookComparisonCell.structure(String.join("\n", settings));
        }
    }
}
