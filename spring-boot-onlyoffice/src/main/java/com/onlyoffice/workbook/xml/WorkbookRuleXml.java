package com.onlyoffice.workbook.xml;

import org.apache.poi.ss.SpreadsheetVersion;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** XLSX 工作表规则共用的范围解析和有限层级 XML 读取。@author WangYunL */
public final class WorkbookRuleXml {
    public static final String XLSX = "http://schemas.openxmlformats.org/spreadsheetml/2006/main";
    public static final String X14 = "http://schemas.microsoft.com/office/spreadsheetml/2009/9/main";
    public static final String XM = "http://schemas.microsoft.com/office/excel/2006/main";
    private static final Pattern SPACES = Pattern.compile("\\s+");
    private static final Pattern CELL = Pattern.compile("\\$?[A-Za-z]{1,3}\\$?[1-9][0-9]{0,6}");

    private WorkbookRuleXml() {
    }

    public static List<String> ranges(String scope) {
        Set<String> addresses = new LinkedHashSet<>();
        for (String entry : SPACES.split(scope.trim())) {
            String raw = entry.replace("$", "").toUpperCase(Locale.ROOT);
            if (raw.isEmpty()) {
                continue;
            }
            try {
                CellRangeAddress area = CellRangeAddress.valueOf(raw);
                area.validate(SpreadsheetVersion.EXCEL2007);
                addresses.add(area.formatAsString());
            } catch (IllegalArgumentException invalid) {
                // 忽略异常引用，仍保留同一规则的其它有效范围。@author WangYunL
            }
        }
        return new ArrayList<>(addresses);
    }

    public static String firstCell(String range) {
        int separator = range.indexOf(':');
        return separator < 0 ? range : range.substring(0, separator);
    }

    /** 首格定位支持整行、整列；公式比较原有范围基准独立保留。@author WangYunL */
    public static String navigationCell(String ranges) {
        CellRangeAddress first = CellRangeAddress.valueOf(ranges.split(" ", 2)[0]);
        return new CellReference(Math.max(0, first.getFirstRow()), Math.max(0, first.getFirstColumn())).formatAsString();
    }

    public static int requireSheet(XSSFWorkbook book, String sheet) {
        int index = book.getSheetIndex(sheet);
        if (index < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择工作簿中存在的工作表");
        }
        return index;
    }

    /** 验证规则与条件格式仅接受工作簿范围内的单个单元格。@author WangYunL */
    public static CellReference requireCell(String address) {
        String raw = address.trim();
        if (!CELL.matcher(raw).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请输入单个单元格地址，例如 B5");
        }
        String normalized = raw.replace("$", "").toUpperCase(Locale.ROOT);
        if (CellReference.classifyCellReference(normalized, SpreadsheetVersion.EXCEL2007) != CellReference.NameType.CELL) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "单元格地址超出 XLSX 范围");
        }
        return new CellReference(normalized);
    }

    /** 筛选原始适用范围，POI 的负边界表示整行或整列未指定边界。@author WangYunL */
    public static boolean covers(List<String> ranges, CellReference cell) {
        if (cell == null) {
            return true;
        }
        for (String token : ranges) {
            if (contains(CellRangeAddress.valueOf(token), cell.getRow(), cell.getCol())) {
                return true;
            }
        }
        return false;
    }

    public static boolean contains(CellRangeAddress range, int row, int column) {
        return within(row, range.getFirstRow(), range.getLastRow())
            && within(column, range.getFirstColumn(), range.getLastColumn());
    }

    private static boolean within(int index, int first, int last) {
        return index >= first && (last < 0 || index <= last);
    }

    public static String normalizeFormula(String formula) {
        String value = formula.trim();
        return value.startsWith("=") ? value.substring(1).trim() : value;
    }

    public static String attribute(Element element, String name, String fallback) {
        String value = element.getAttribute(name);
        return value.isEmpty() ? fallback : value;
    }

    public static boolean enabled(Element element, String name) {
        String value = element.getAttribute(name).trim();
        return "1".equals(value) || Boolean.parseBoolean(value);
    }

    /** 读取字段省略时的保存默认值，兼容可选的设置节点。@author WangYunL */
    public static boolean setting(Element element, String name, boolean fallback) {
        return element == null || !element.hasAttribute(name) ? fallback : enabled(element, name);
    }

    public static Element child(Node parent, String local) {
        return parent == null || parent.getNamespaceURI() == null ? null : child(parent, parent.getNamespaceURI(), local);
    }

    public static List<Element> children(Node parent, String local) {
        List<Element> result = new ArrayList<>();
        if (parent != null && parent.getNamespaceURI() != null) {
            String namespace = parent.getNamespaceURI();
            for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
                if (named(node, namespace, local)) {
                    result.add((Element) node);
                }
            }
        }
        return result;
    }

    public static Element child(Node parent, String namespace, String local) {
        if (parent == null) {
            return null;
        }
        for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (named(node, namespace, local)) {
                return (Element) node;
            }
        }
        return null;
    }

    public static boolean named(Node node, String namespace, String local) {
        return namespace.equals(node.getNamespaceURI()) && local.equals(node.getLocalName());
    }

    public static String text(Node element) {
        StringBuilder value = new StringBuilder();
        if (element != null) {
            for (Node node = element.getFirstChild(); node != null; node = node.getNextSibling()) {
                if (node.getNodeType() == Node.TEXT_NODE || node.getNodeType() == Node.CDATA_SECTION_NODE) {
                    value.append(node.getNodeValue());
                }
            }
        }
        return value.toString();
    }
}
