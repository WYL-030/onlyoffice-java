package com.onlyoffice.workbook.inspection.validation;

import com.onlyoffice.workbook.comparison.WorkbookComparisonCell;
import com.onlyoffice.workbook.inspection.WorkbookExternalFormula;
import com.onlyoffice.workbook.inspection.WorkbookFormulaInspection;

import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTConditionalFormatting;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTWorksheet;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import static com.onlyoffice.workbook.xml.WorkbookRuleXml.X14;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.XLSX;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.XM;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.child;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.enabled;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.firstCell;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.named;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.normalizeFormula;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.ranges;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.text;

/** 读取工作表已保存的条件格式声明，合并标准数据条及其 Office 扩展属性。@author WangYunL */
final class WorkbookConditionalFormatReader {
    private static final String CONDITION = "conditionalFormatting";
    private static final String RULE = "cfRule";
    private static final String PRIORITY = "priority";
    private static final String STOP_IF_TRUE = "stopIfTrue";
    private static final String ID = "id";
    private static final String EXT = "ext";
    private static final String DATA_BAR = "dataBar";
    private static final String TOP_10 = "top10";
    private static final String AVERAGE = "aboveAverage";
    private static final String[] VISUALS = {"colorScale", DATA_BAR, "iconSet"};
    private static final Pattern CONSTANT = Pattern.compile("[+-]?(?:\\d+(?:\\.\\d*)?|\\.\\d+)(?:[Ee][+-]?\\d+)?");
    private final WorkbookConditionalFormatStyle style;
    private final Map<String, Element> companions = new HashMap<>();

    private WorkbookConditionalFormatReader(XSSFSheet sheet) {
        style = new WorkbookConditionalFormatStyle(sheet.getWorkbook());
    }

    static List<Rule> read(XSSFSheet sheet) {
        WorkbookConditionalFormatReader reader = new WorkbookConditionalFormatReader(sheet);
        CTWorksheet source = sheet.getCTWorksheet();
        List<Rule> extended = reader.readExtensions(source);
        List<Rule> rules = new ArrayList<>();
        for (CTConditionalFormatting format : source.getConditionalFormattingList()) {
            reader.group((Element) format.getDomNode(), XLSX, rules);
        }
        rules.addAll(extended);
        rules.sort(Comparator.comparingInt(rule -> rule.priority));
        for (int i = 0; i < rules.size(); i++) {
            rules.get(i).position = i + 1;
        }
        return rules;
    }

    private List<Rule> readExtensions(CTWorksheet source) {
        List<Rule> extended = new ArrayList<>();
        if (!source.isSetExtLst()) {
            return extended;
        }
        Node root = source.getExtLst().getDomNode();
        for (Node entry = root.getFirstChild(); entry != null; entry = entry.getNextSibling()) {
            Element groups = child(entry, X14, "conditionalFormattings");
            if (groups != null) {
                for (Node group = groups.getFirstChild(); group != null; group = group.getNextSibling()) {
                    if (named(group, X14, CONDITION)) {
                        group((Element) group, X14, extended);
                    }
                }
            }
        }
        return extended;
    }

    private void group(Element group, String namespace, List<Rule> output) {
        String rawScope = X14.equals(namespace) ? text(child(group, XM, "sqref")) : group.getAttribute("sqref");
        List<String> scope = ranges(rawScope);
        for (Node node = group.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (named(node, namespace, RULE)) {
                add((Element) node, namespace, scope, output);
            }
        }
    }

    private void add(Element rule, String namespace, List<String> scope, List<Rule> output) {
        String type = rule.getAttribute("type");
        if (X14.equals(namespace) && !rule.hasAttribute(PRIORITY)) {
            // 补充型规则通过标识附加到标准数据条，避免重复计为一条规则。@author WangYunL
            if (DATA_BAR.equals(type) && rule.hasAttribute(ID)) {
                companions.put(rule.getAttribute(ID).trim().toLowerCase(Locale.ROOT), rule);
            }
            return;
        }
        if (scope.isEmpty() || type.isEmpty()) {
            return;
        }
        Element companion = DATA_BAR.equals(type) ? companions.get(companionId(rule)) : null;
        List<String> settings = settings(rule, type);
        List<String> formulas = formulas(rule, namespace);
        for (String formula : formulas) {
            settings.add("条件值或公式 · " + formula);
        }
        append(settings, "应用样式", style.differential(rule, namespace));
        append(settings, "显示设置", style.visual(rule, namespace, companion));
        List<String> thresholds = companion == null ? thresholdFormulas(rule, namespace) : thresholdFormulas(companion, X14);
        boolean formulaAnchor = formulas.stream().anyMatch(WorkbookConditionalFormatReader::mayReferToCell) || !thresholds.isEmpty();
        output.add(new Rule(scope, type, settings, priority(rule), formulaAnchor, enabled(rule, STOP_IF_TRUE),
            new Dependencies(formulas, thresholds)));
    }

    private static String companionId(Element rule) {
        Element extensions = child(rule, XLSX, "extLst");
        if (extensions == null) {
            return "";
        }
        for (Node entry = extensions.getFirstChild(); entry != null; entry = entry.getNextSibling()) {
            if (named(entry, XLSX, EXT)) {
                String id = text(child(entry, X14, ID)).trim();
                if (!id.isEmpty()) {
                    return id.toLowerCase(Locale.ROOT);
                }
            }
        }
        return "";
    }

    private static List<String> settings(Element rule, String type) {
        List<String> values = new ArrayList<>();
        values.add("类型 · " + typeLabel(type));
        append(values, "比较方式", operatorLabel(rule.getAttribute("operator")));
        append(values, "文本", rule.getAttribute("text"));
        append(values, "时间段", rule.getAttribute("timePeriod"));
        if (TOP_10.equals(type)) {
            append(values, "名次", rule.getAttribute("rank"));
            append(values, "从末尾计算", yesNo(enabled(rule, "bottom")));
            append(values, "按百分比", yesNo(enabled(rule, "percent")));
        }
        if (AVERAGE.equals(type)) {
            append(values, "方向", enabledOrDefault(rule, AVERAGE) ? "高于平均值" : "低于平均值");
            append(values, "含等于平均值", yesNo(enabled(rule, "equalAverage")));
            append(values, "标准偏差", rule.getAttribute("stdDev"));
        }
        append(values, "满足条件时停止", yesNo(enabled(rule, STOP_IF_TRUE)));
        return values;
    }

    private static boolean enabledOrDefault(Element rule, String field) {
        return !rule.hasAttribute(field) || enabled(rule, field);
    }

    private static void append(List<String> values, String label, String value) {
        if (!value.isEmpty()) {
            values.add(label + " · " + value);
        }
    }

    private static String yesNo(boolean state) {
        return state ? "是" : "否";
    }

    private static List<String> formulas(Element rule, String namespace) {
        List<String> values = new ArrayList<>();
        for (Node node = rule.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (named(node, namespace, "formula") || named(node, XM, "f")) {
                values.add(normalizeFormula(text(node)));
            }
        }
        return values;
    }

    private static boolean mayReferToCell(String formula) {
        return !formula.isEmpty() && !CONSTANT.matcher(formula).matches()
            && !(formula.startsWith("\"") && formula.endsWith("\""));
    }

    /** 读取公式阈值的实际来源，标准规则使用属性，Office 扩展使用内部公式节点。@author WangYunL */
    private static List<String> thresholdFormulas(Element rule, String namespace) {
        List<String> formulas = new ArrayList<>();
        for (String visual : VISUALS) {
            Element value = child(rule, namespace, visual);
            if (value == null) {
                continue;
            }
            for (Node node = value.getFirstChild(); node != null; node = node.getNextSibling()) {
                if (named(node, namespace, "cfvo")) {
                    Element threshold = (Element) node;
                    String type = threshold.getAttribute("type");
                    if ("formula".equals(type)) {
                        String expression = X14.equals(namespace) ? text(child(threshold, XM, "f")) : threshold.getAttribute("val");
                        formulas.add(normalizeFormula(expression));
                    }
                }
            }
        }
        return formulas;
    }

    /** 只从公式字段读取引用，按条件与显示阈值分开记录。@author WangYunL */
    static final class Dependencies {
        final List<String> broken = new ArrayList<>();
        final Map<String, Set<Integer>> external = new LinkedHashMap<>();

        Dependencies(List<String> formulas, List<String> thresholds) {
            add("条件公式", formulas);
            add("显示阈值", thresholds);
        }

        private void add(String origin, List<String> expressions) {
            if (expressions.stream().anyMatch(WorkbookFormulaInspection::hasBrokenReference)) {
                broken.add(origin);
            }
            Set<Integer> slots = new LinkedHashSet<>();
            for (String expression : expressions) {
                slots.addAll(WorkbookExternalFormula.references(expression));
            }
            if (!slots.isEmpty()) {
                external.put(origin, slots);
            }
        }
    }

    private static int priority(Element rule) {
        try {
            int order = Integer.parseInt(rule.getAttribute(PRIORITY));
            return order > 0 ? order : Integer.MAX_VALUE;
        } catch (NumberFormatException invalid) {
            return Integer.MAX_VALUE;
        }
    }

    /** 单文件清单与规则比较使用相同的显示名称。@author WangYunL */
    static String typeLabel(String type) {
        switch (type) {
            case "cellIs": return "单元格值";
            case "expression": return "公式";
            case TOP_10: return "前后若干项";
            case AVERAGE: return "与平均值比较";
            case "containsText": return "包含文本";
            case "notContainsText": return "不含文本";
            case "beginsWith": return "文本开头";
            case "endsWith": return "文本结尾";
            case "timePeriod": return "时间段";
            case "containsBlanks": return "空值";
            case "notContainsBlanks": return "非空值";
            case "containsErrors": return "错误值";
            case "notContainsErrors": return "非错误值";
            case "duplicateValues": return "重复值";
            case "uniqueValues": return "唯一值";
            case "colorScale": return "色阶";
            case DATA_BAR: return "数据条";
            case "iconSet": return "图标集";
            default: return type;
        }
    }

    private static String operatorLabel(String operator) {
        switch (operator) {
            case "between": return "介于";
            case "notBetween": return "不介于";
            case "equal": return "等于";
            case "notEqual": return "不等于";
            case "greaterThan": return "大于";
            case "greaterThanOrEqual": return "大于或等于";
            case "lessThan": return "小于";
            case "lessThanOrEqual": return "小于或等于";
            default: return operator;
        }
    }

    /** 几何范围、用于定位的首格及公式基准分别保存。@author WangYunL */
    static final class Rule {
        final String address;
        final String type;
        final String anchor;
        final List<String> scope;
        final List<String> settings;
        final Dependencies dependencies;
        final int priority;
        final boolean stopIfTrue;
        int position;

        Rule(List<String> ranges, String type, List<String> settings, int priority, boolean formulaAnchor, boolean stopIfTrue,
             Dependencies dependencies) {
            address = String.join(" ", ranges);
            scope = new ArrayList<>(ranges);
            Collections.sort(scope);
            anchor = formulaAnchor ? firstCell(ranges.get(0)) : "";
            this.type = type;
            this.settings = settings;
            this.dependencies = dependencies;
            this.priority = priority;
            this.stopIfTrue = stopIfTrue;
        }

        WorkbookComparisonCell cell() {
            return WorkbookComparisonCell.structure("工作表顺序 · " + position + "\n" + String.join("\n", settings));
        }
    }
}
