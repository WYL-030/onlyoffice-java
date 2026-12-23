package com.onlyoffice.workbook.comparison;

import com.onlyoffice.workbook.inspection.validation.WorkbookConditionalFormatStyle;

import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFTable;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTTable;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTTableColumn;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTTableStyle;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTTableStyleElement;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTTableStyleInfo;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTTableStyles;
import org.w3c.dom.Element;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.StringJoiner;
import java.util.function.Predicate;

import static com.onlyoffice.workbook.xml.WorkbookRuleXml.XLSX;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.child;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.enabled;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.normalizeFormula;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.text;

/** 读取 XLSX 表格对象的结构、列公式与实际样式，忽略文件内部的表和列编号。@author WangYunL */
final class WorkbookStructuredTableReader {
    private static final String NONE = "无";
    private static final String HEADER = "表头样式 · ";
    private static final String DATA = "数据样式 · ";
    private static final String TOTALS = "汇总行样式 · ";
    private static final String ARRAY_FORMULA = "数组公式 · ";
    private static final List<String> STYLE_REFS = Arrays.asList("headerRowDxfId", "dataDxfId", "totalsRowDxfId",
        "headerRowBorderDxfId", "tableBorderDxfId", "totalsRowBorderDxfId");
    private static final List<String> STYLE_LABELS = Arrays.asList("表头增量样式", "数据增量样式", "汇总行增量样式",
        "表头边框", "表格边框", "汇总行边框");
    private final WorkbookConditionalFormatStyle styles;
    private final Map<String, String> tableStyles = new LinkedHashMap<>();

    private WorkbookStructuredTableReader(XSSFWorkbook workbook) {
        styles = new WorkbookConditionalFormatStyle(workbook);
        CTTableStyles source = workbook.getStylesSource().getCTStylesheet().getTableStyles();
        if (source != null) {
            for (CTTableStyle style : source.getTableStyleList()) {
                tableStyles.put(style.getName(), customStyle(style));
            }
        }
    }

    static List<Table> read(XSSFWorkbook workbook) {
        return read(workbook, name -> true);
    }

    /** 指定范围内只读取选中工作表的格式化表格。@author WangYunL */
    static List<Table> read(XSSFWorkbook workbook, Predicate<String> included) {
        WorkbookStructuredTableReader reader = new WorkbookStructuredTableReader(workbook);
        List<Table> tables = new ArrayList<>();
        for (int i = 0; i < workbook.getNumberOfSheets(); i++) {
            XSSFSheet sheet = workbook.getSheetAt(i);
            if (!included.test(sheet.getSheetName())) {
                continue;
            }
            for (XSSFTable source : sheet.getTables()) {
                Table table = reader.readTable(source, sheet.getSheetName());
                if (table != null) {
                    tables.add(table);
                }
            }
        }
        return tables;
    }

    private Table readTable(XSSFTable source, String sheet) {
        CTTable table = source.getCTTable();
        String label = Objects.toString(table.getDisplayName(), "");
        String internal = Objects.toString(table.getName(), "");
        String name = label.isEmpty() ? internal : label;
        CellRangeAddress area = WorkbookTableFilters.range(table.getRef());
        if (name.isEmpty() || area == null) {
            return null;
        }
        List<Column> columns = readColumns(table);
        List<String> headers = new ArrayList<>(columns.size());
        columns.forEach(column -> headers.add(column.name));
        Map<String, String> groups = new LinkedHashMap<>();
        groups.put("表名", internal.isEmpty() || name.equals(internal) ? name : name + " · 内部名称 " + internal);
        groups.put("位置", sheet + "!" + area.formatAsString());
        groups.put("表头与汇总行", "表头 " + table.getHeaderRowCount() + " 行 · 汇总 " + table.getTotalsRowCount() + " 行");
        groups.put("表格样式", tableStyle(table));
        groups.put("筛选与排序", WorkbookTableFilters.read(table, area, headers, styles));
        groups.put("备注", nonempty(table.getComment()));
        return new Table(name, sheet, area, groups, columns);
    }

    private List<Column> readColumns(CTTable table) {
        List<Column> columns = new ArrayList<>();
        if (table.getTableColumns() != null) {
            int index = 0;
            for (CTTableColumn source : table.getTableColumns().getTableColumnList()) {
                Map<String, String> groups = new LinkedHashMap<>();
                String name = Objects.toString(source.getName(), "");
                Element definition = (Element) source.getDomNode();
                groups.put("列名", name);
                groups.put("计算列公式", nonempty(formula(child(definition, XLSX, "calculatedColumnFormula"))));
                groups.put("汇总方式", totals(definition));
                groups.put("列样式", columnStyle(source));
                columns.add(new Column(name, index++, groups));
            }
        }
        return columns;
    }

    private static String totals(Element source) {
        StringJoiner values = new StringJoiner(" · ").setEmptyValue(NONE);
        String function = source.getAttribute("totalsRowFunction");
        if (!function.isEmpty()) {
            values.add(totalFunction(function));
        }
        append(values, "标签 ", source.getAttribute("totalsRowLabel"));
        append(values, "公式 ", formula(child(source, XLSX, "totalsRowFormula")));
        return values.toString();
    }

    private static String totalFunction(String function) {
        switch (function) {
            case "sum": return "求和";
            case "min": return "最小值";
            case "max": return "最大值";
            case "count": return "计数";
            case "countNums": return "数值计数";
            case "average": return "平均值";
            case "stdDev": return "标准差";
            case "var": return "方差";
            case "custom": return "自定义";
            case "none": return NONE;
            default: return function;
        }
    }

    /** 精简架构包缺少部分列公式资源，按原始公式元素读取。@author WangYunL */
    private static String formula(Element formula) {
        if (formula == null) {
            return "";
        }
        String value = normalizeFormula(text(formula));
        return enabled(formula, "array") ? ARRAY_FORMULA + value : value;
    }

    private String tableStyle(CTTable table) {
        CTTableStyleInfo info = table.getTableStyleInfo();
        StringJoiner description = new StringJoiner("\n");
        String name = info == null ? null : info.getName();
        description.add("样式名称 · " + nonempty(name));
        description.add("首列强调 · " + yesNo(info != null && info.getShowFirstColumn()));
        description.add("末列强调 · " + yesNo(info != null && info.getShowLastColumn()));
        description.add("隔行显示 · " + yesNo(info != null && info.getShowRowStripes()));
        description.add("隔列显示 · " + yesNo(info != null && info.getShowColumnStripes()));
        append(description, "自定义样式 · ", tableStyles.get(name));
        append(description, HEADER, table.getHeaderRowCellStyle());
        append(description, DATA, table.getDataCellStyle());
        append(description, TOTALS, table.getTotalsRowCellStyle());
        appendDifferentials(description, (Element) table.getDomNode());
        return description.toString();
    }

    private String columnStyle(CTTableColumn source) {
        StringJoiner description = new StringJoiner("\n").setEmptyValue(NONE);
        append(description, HEADER, source.getHeaderRowCellStyle());
        append(description, DATA, source.getDataCellStyle());
        append(description, TOTALS, source.getTotalsRowCellStyle());
        appendDifferentials(description, (Element) source.getDomNode());
        return description.toString();
    }

    private void appendDifferentials(StringJoiner description, Element node) {
        for (int i = 0; i < STYLE_REFS.size(); i++) {
            append(description, STYLE_LABELS.get(i) + " · ", styles.differentialByIndex(node.getAttribute(STYLE_REFS.get(i))));
        }
    }

    /** 样式名称相同也可能改了实际格式，按样式作用区域核对。@author WangYunL */
    private String customStyle(CTTableStyle style) {
        List<String> parts = new ArrayList<>();
        for (CTTableStyleElement item : style.getTableStyleElementList()) {
            String part = Objects.toString(item.getType(), "");
            String size = item.isSetSize() ? " · 条带大小 " + item.getSize() : "";
            String format = item.isSetDxfId() ? styles.differentialByIndex(Long.toString(item.getDxfId())) : "";
            parts.add(stylePart(part) + size + " · " + format);
        }
        Collections.sort(parts);
        return String.join("\n", parts);
    }

    private static String stylePart(String part) {
        switch (part) {
            case "wholeTable": return "整个表格";
            case "headerRow": return "表头";
            case "totalRow": return "汇总行";
            case "firstColumn": return "第一列";
            case "lastColumn": return "最后一列";
            case "firstRowStripe": return "第一组隔行样式";
            case "secondRowStripe": return "第二组隔行样式";
            case "firstColumnStripe": return "第一组隔列样式";
            case "secondColumnStripe": return "第二组隔列样式";
            default: return part;
        }
    }

    private static void append(StringJoiner text, String label, String value) {
        if (value != null && !value.isEmpty()) {
            text.add(label + value);
        }
    }

    private static String nonempty(String value) {
        return value == null || value.isEmpty() ? NONE : value;
    }

    private static String yesNo(boolean value) {
        return value ? "是" : "否";
    }

    /** 表格级定义与每列设置分别保存，方便将差异定位到具体列。@author WangYunL */
    static final class Table {
        final String name;
        final String sheet;
        final CellRangeAddress area;
        final Map<String, String> groups;
        final List<Column> columns;

        Table(String name, String sheet, CellRangeAddress area, Map<String, String> groups, List<Column> columns) {
            this.name = name;
            this.sheet = sheet;
            this.area = area;
            this.groups = groups;
            this.columns = columns;
        }

        String nameKey() {
            return name.toLowerCase(Locale.ROOT);
        }

        String locationKey() {
            return sheet.toLowerCase(Locale.ROOT) + "\0" + area.formatAsString();
        }

        String target(Column column) {
            if (column == null) {
                return area.formatAsString();
            }
            int index = area.getFirstColumn() + column.index;
            return index > area.getLastColumn() ? null
                : new CellRangeAddress(area.getFirstRow(), area.getLastRow(), index, index).formatAsString();
        }
    }

    /** 列的业务标识使用名称和实际顺序，XML 内部编号不参与判定。@author WangYunL */
    static final class Column {
        final String name;
        final int index;
        final Map<String, String> groups;

        Column(String name, int index, Map<String, String> groups) {
            this.name = name;
            this.index = index;
            this.groups = groups;
        }

        String key() {
            return name.toLowerCase(Locale.ROOT);
        }
    }
}
