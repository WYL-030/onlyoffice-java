package com.onlyoffice.workbook.comparison;

import com.onlyoffice.workbook.inspection.validation.WorkbookConditionalFormatStyle;

import org.apache.poi.ss.SpreadsheetVersion;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTTable;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.StringJoiner;
import java.util.TreeMap;

import static com.onlyoffice.workbook.xml.WorkbookRuleXml.XLSX;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.attribute;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.child;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.named;

/** 读取表格及工作表的筛选和排序，分别保留表格相对位置及工作表绝对位置。@author WangYunL */
public final class WorkbookTableFilters {
    private static final String FILTER_OFF = "筛选关闭";
    private static final String FILTER_ON = "筛选开启";
    private static final String RANGE_OFFSET = "筛选范围偏移 · ";
    private static final String SORT = "排序 · ";
    private static final String AUTO_FILTER = "autoFilter";
    private static final String SORT_STATE = "sortState";
    private static final String REF = "ref";
    private static final String DXF_ID = "dxfId";
    private static final String DESCENDING = "descending";
    private static final String CASE_SENSITIVE = "caseSensitive";
    private static final String COLUMN_SORT = "columnSort";
    private static final String FILTER_COLUMN = "filterColumn";
    private static final String SHOW_BUTTON = "showButton";
    private static final String HIDDEN_BUTTON = "hiddenButton";
    private static final String ENABLED = "true";
    private static final String DISABLED = "false";
    private static final String FILTERS = "filters";
    private static final String CUSTOM_FILTERS = "customFilters";
    private static final String SORT_BY = "sortBy";
    private static final String ALL = "and";
    private static final String BLANK = "blank";
    private static final int MAX_DEPTH = 6;
    private final CellRangeAddress area;
    private final WorkbookConditionalFormatStyle styles;
    private final List<String> headers;

    private WorkbookTableFilters(CellRangeAddress area, List<String> headers, WorkbookConditionalFormatStyle styles) {
        this.area = area;
        this.headers = headers;
        this.styles = styles;
    }

    static String read(CTTable table, CellRangeAddress area, List<String> headers, WorkbookConditionalFormatStyle styles) {
        return new WorkbookTableFilters(area, headers, styles).describe(table);
    }

    /** 工作表规则以保存范围为定位依据，解析条件时复用表格规则的标准化。@author WangYunL */
    static Worksheet readWorksheet(XSSFSheet sheet) {
        Node root = sheet.getCTWorksheet().getDomNode();
        Element filter = child(root, XLSX, AUTO_FILTER);
        Element sheetSort = child(root, XLSX, SORT_STATE);
        if (filter == null && sheetSort == null) {
            return null;
        }
        WorkbookTableFilters reader = new WorkbookTableFilters(null, Collections.emptyList(),
            new WorkbookConditionalFormatStyle(sheet.getWorkbook()));
        StringJoiner description = new StringJoiner("\n");
        description.add(filter == null ? FILTER_OFF : FILTER_ON);
        CellRangeAddress filterRange = filter == null ? null : range(filter.getAttribute(REF));
        if (filter != null) {
            description.add("筛选范围 · " + reader.property(REF, filter.getAttribute(REF)));
            reader.appendColumns(description, filter, filterRange);
            Element filterSort = child(filter, XLSX, SORT_STATE);
            if (filterSort != null) {
                description.add("筛选内排序 · " + reader.properties(filterSort, 0));
            }
        }
        if (sheetSort != null) {
            description.add("工作表排序 · " + reader.properties(sheetSort, 0));
        }
        CellRangeAddress target = filterRange != null ? filterRange : sheetSort == null ? null : range(sheetSort.getAttribute(REF));
        return new Worksheet(target == null ? null : target.formatAsString(), description.toString());
    }

    public static CellRangeAddress range(String value) {
        if (value == null || value.isEmpty()) {
            return null;
        }
        try {
            CellRangeAddress result = CellRangeAddress.valueOf(value.replace("$", "").toUpperCase(Locale.ROOT));
            result.validate(SpreadsheetVersion.EXCEL2007);
            return result;
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    private String describe(CTTable table) {
        Node root = table.getDomNode();
        Element filter = child(root, XLSX, AUTO_FILTER);
        StringJoiner result = new StringJoiner("\n");
        result.add(filter == null ? FILTER_OFF : FILTER_ON);
        if (filter != null) {
            appendFilter(result, filter, table.getTotalsRowCount());
        }
        Element sort = sortState(root, filter);
        if (sort != null) {
            result.add(SORT + properties(sort, 0));
        }
        return result.toString();
    }

    private static Element sortState(Node root, Element filter) {
        Element sort = child(root, XLSX, SORT_STATE);
        return sort == null ? child(filter, XLSX, SORT_STATE) : sort;
    }

    private void appendFilter(StringJoiner result, Element filter, long totals) {
        CellRangeAddress ref = range(filter.getAttribute(REF));
        if (ref != null) {
            boolean defaultRows = ref.getFirstRow() == area.getFirstRow() && ref.getLastRow() == area.getLastRow() - totals;
            boolean defaultColumns = ref.getFirstColumn() == area.getFirstColumn() && ref.getLastColumn() == area.getLastColumn();
            if (!defaultRows || !defaultColumns) {
                result.add(RANGE_OFFSET + offsets(ref));
            }
        }
        appendColumns(result, filter, null);
    }

    private void appendColumns(StringJoiner result, Element filter, CellRangeAddress sheetRange) {
        List<String> entries = new ArrayList<>();
        // POI 精简架构包未暴露完整筛选列类型，直接读取 XLSX XML 中的具体规则。@author WangYunL
        for (Node item = filter.getFirstChild(); item != null; item = item.getNextSibling()) {
            if (named(item, XLSX, FILTER_COLUMN)) {
                String descriptor = filterColumn((Element) item, sheetRange);
                if (!descriptor.isEmpty()) {
                    entries.add(descriptor);
                }
            }
        }
        Collections.sort(entries);
        entries.forEach(result::add);
    }

    private String filterColumn(Element column, CellRangeAddress sheetRange) {
        StringJoiner rules = new StringJoiner(" · ");
        if (flag(column.getAttribute(HIDDEN_BUTTON)) || !flag(attribute(column, SHOW_BUTTON, ENABLED))) {
            rules.add("隐藏按钮");
        }
        for (Node item = column.getFirstChild(); item != null; item = item.getNextSibling()) {
            if (item instanceof Element) {
                rules.add(properties((Element) item, 0));
            }
        }
        if (rules.length() == 0) {
            return "";
        }
        long index = columnIndex(column.getAttribute("colId"));
        String field = index < headers.size() && index >= 0 ? headers.get((int) index) : "第 " + (index + 1) + " 列";
        if (sheetRange != null && index >= 0 && index <= sheetRange.getLastColumn() - sheetRange.getFirstColumn()) {
            field = CellReference.convertNumToColString(sheetRange.getFirstColumn() + (int) index) + " 列";
        }
        return field + " · " + rules;
    }

    private static long columnIndex(String value) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException invalid) {
            return 0;
        }
    }

    private String properties(Element element, int depth) {
        String kind = element.getLocalName();
        Map<String, String> attributes = attributes(element);
        StringJoiner result = new StringJoiner(" · ");
        attributes.forEach((key, value) -> result.add(property(key, value)));
        if (depth < MAX_DEPTH) {
            List<String> children = new ArrayList<>();
            for (Node node = element.getFirstChild(); node != null; node = node.getNextSibling()) {
                if (node instanceof Element) {
                    children.add(properties((Element) node, depth + 1));
                }
            }
            if (FILTERS.equals(kind) || CUSTOM_FILTERS.equals(kind)) {
                Collections.sort(children);
            }
            children.forEach(result::add);
        }
        return result.length() == 0 ? label(kind) : label(kind) + "（" + result + "）";
    }

    private static Map<String, String> attributes(Element element) {
        Map<String, String> values = new TreeMap<>();
        NamedNodeMap attributes = element.getAttributes();
        for (int i = 0; i < attributes.getLength(); i++) {
            Node item = attributes.item(i);
            String namespace = item.getNamespaceURI();
            if (namespace == null || namespace.isEmpty()) {
                String name = item.getNodeName();
                values.put(name, item.getNodeValue());
            }
        }
        addDefaults(values, element.getLocalName());
        return values;
    }

    private static void addDefaults(Map<String, String> values, String element) {
        switch (element) {
            case SORT_STATE:
                values.putIfAbsent(COLUMN_SORT, DISABLED);
                values.putIfAbsent(CASE_SENSITIVE, DISABLED);
                break;
            case "sortCondition":
                values.putIfAbsent(DESCENDING, DISABLED);
                values.putIfAbsent(SORT_BY, "value");
                break;
            case CUSTOM_FILTERS:
                values.putIfAbsent(ALL, DISABLED);
                break;
            case FILTERS:
                values.putIfAbsent(BLANK, DISABLED);
                break;
            default:
                break;
        }
    }

    private String property(String key, String value) {
        switch (key) {
            case REF:
                CellRangeAddress reference = range(value);
                if (reference == null) {
                    return value;
                }
                return area == null ? reference.formatAsString() : offsets(reference);
            case DXF_ID:
                return styles.differentialByIndex(value);
            case DESCENDING:
                return flag(value) ? "降序" : "升序";
            case CASE_SENSITIVE:
                return flag(value) ? "区分大小写" : "不区分大小写";
            case COLUMN_SORT:
                return flag(value) ? "按列排序" : "按行排序";
            case ALL:
                return flag(value) ? "同时满足" : "至少满足一项";
            case BLANK:
                return flag(value) ? "包含空白" : "排除空白";
            case "val":
                return value;
            default:
                return label(key) + " " + value;
        }
    }

    private String offsets(CellRangeAddress ref) {
        return "左上偏移 " + (ref.getFirstRow() - area.getFirstRow()) + " 行 " + (ref.getFirstColumn() - area.getFirstColumn())
            + " 列 · 右下偏移 " + (ref.getLastRow() - area.getLastRow()) + " 行 " + (ref.getLastColumn() - area.getLastColumn()) + " 列";
    }

    private static boolean flag(String value) {
        return "1".equals(value) || Boolean.parseBoolean(value);
    }

    /** 可独立定位的工作表筛选与排序摘要。@author WangYunL */
    static final class Worksheet {
        final String address;
        final String description;

        Worksheet(String address, String description) {
            this.address = address;
            this.description = description;
        }
    }

    private static String label(String name) {
        switch (name) {
            case FILTERS: return "列表筛选";
            case "filter": return "选项";
            case CUSTOM_FILTERS: return "自定义筛选";
            case "customFilter": return "条件";
            case "dateGroupItem": return "日期分组";
            case "dynamicFilter": return "动态筛选";
            case "top10": return "前后若干项";
            case "colorFilter": return "颜色筛选";
            case "iconFilter": return "图标筛选";
            case "sortState": return "排序设置";
            case "sortCondition": return "排序字段";
            case "operator": return "运算符";
            case "type": return "类型";
            case SORT_BY: return "排序依据";
            default: return name;
        }
    }
}
