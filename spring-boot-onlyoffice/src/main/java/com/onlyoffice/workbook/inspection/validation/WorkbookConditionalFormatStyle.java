package com.onlyoffice.workbook.inspection.validation;

import com.onlyoffice.workbook.comparison.WorkbookCellAppearance;

import org.apache.poi.xssf.model.StylesTable;
import org.apache.poi.xssf.usermodel.XSSFColor;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.StringJoiner;
import java.util.TreeMap;

import static com.onlyoffice.workbook.xml.WorkbookRuleXml.X14;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.XLSX;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.XM;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.child;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.enabled;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.normalizeFormula;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.text;

/** 解析条件格式的实际增量样式和视觉设定，工作簿里的样式索引只用于查找。@author WangYunL */
public final class WorkbookConditionalFormatStyle {
    private static final int MAX_STYLE_DEPTH = 6;
    private static final int RGB_LENGTH = 6;
    private static final int ARGB_LENGTH = 8;
    private static final int HEX_RADIX = 16;
    private static final String RGB = "rgb";
    private static final String THEME = "theme";
    private static final String INDEXED = "indexed";
    private static final String TINT = "tint";
    private static final String COLOR = "color";
    private static final String FILL_COLOR = "fillColor";
    private static final String FORMAT_CODE = "formatCode";
    private static final String NUM_FMT_ID = "numFmtId";
    private static final String AUTO = "auto";
    private static final String VALUE = "val";
    private static final String TRUE = "true";
    private static final String DEFAULT_MIN = "10";
    private static final String DEFAULT_MAX = "90";
    private static final String DEFAULT_ICON_SET = "3TrafficLights1";
    private static final String[] BARS = {"colorScale", "dataBar", "iconSet"};
    private final XSSFWorkbook workbook;
    private final StylesTable styles;
    private final Map<String, String> cached = new HashMap<>();

    public WorkbookConditionalFormatStyle(XSSFWorkbook workbook) {
        this.workbook = workbook;
        styles = workbook.getStylesSource();
    }

    String differential(Element rule, String namespace) {
        Element inline = child(rule, namespace, "dxf");
        if (inline != null) {
            return format(inline);
        }
        String index = rule.getAttribute("dxfId");
        return differentialByIndex(index);
    }

    /** 复用真实增量样式，供条件格式及表格定义核对局部样式引用。@author WangYunL */
    public String differentialByIndex(String index) {
        return index.isEmpty() ? "" : cached.computeIfAbsent(index, this::fromIndex);
    }

    private String fromIndex(String raw) {
        try {
            int index = Integer.parseInt(raw);
            if (index >= 0 && index < styles._getDXfsSize()) {
                return format((Element) styles.getDxfAt(index).getDomNode());
            }
        } catch (NumberFormatException invalid) {
            // 无效索引无法解析出样式，仍继续比较条件和适用范围。@author WangYunL
        }
        return "格式定义缺失";
    }

    private String format(Element root) {
        StringJoiner values = new StringJoiner("\n");
        for (Node node = root.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element) {
                values.add(describe((Element) node, 0));
            }
        }
        return values.toString();
    }

    String visual(Element rule, String namespace, Element companion) {
        if (companion != null) {
            Element modern = child(companion, X14, "dataBar");
            if (modern != null) {
                return extendedDataBar(rule, modern);
            }
        }
        for (String type : BARS) {
            Element visualization = child(rule, namespace, type);
            if (visualization != null) {
                return describe(visualization, 0);
            }
        }
        return "";
    }

    /** 扩展数据条优先使用扩展阈值及外观，正值颜色在旧格式声明中保留。@author WangYunL */
    private String extendedDataBar(Element rule, Element modern) {
        Element legacy = child(rule, XLSX, "dataBar");
        Element fallbackColor = child(legacy, XLSX, COLOR);
        String description = describe(modern, 0);
        if (fallbackColor != null && child(modern, X14, FILL_COLOR) == null) {
            return description + " · 正值颜色 " + color(fallbackColor);
        }
        return description;
    }

    private String describe(Element element, int depth) {
        String name = element.getLocalName();
        if (name.toLowerCase(Locale.ROOT).endsWith(COLOR)) {
            return label(name) + " " + color(element);
        }
        Map<String, String> properties = properties(element, name);
        StringJoiner details = new StringJoiner(" · ");
        properties.forEach((key, value) -> details.add(describeValue(name, key, value)));
        if (depth < MAX_STYLE_DEPTH) {
            for (Node node = element.getFirstChild(); node != null; node = node.getNextSibling()) {
                if (node instanceof Element) {
                    details.add(describe((Element) node, depth + 1));
                }
            }
        }
        if (XM.equals(element.getNamespaceURI())) {
            details.add(normalizeFormula(text(element)));
        }
        return details.length() == 0 ? label(name) : label(name) + "（" + details + "）";
    }

    private static Map<String, String> properties(Element element, String name) {
        Map<String, String> values = new TreeMap<>();
        NamedNodeMap attributes = element.getAttributes();
        for (int i = 0; i < attributes.getLength(); i++) {
            Node item = attributes.item(i);
            String namespace = item.getNamespaceURI();
            if (namespace == null || namespace.isEmpty()) {
                values.put(item.getNodeName(), item.getNodeValue());
            }
        }
        switch (name) {
            case "numFmt":
                if (values.containsKey(FORMAT_CODE)) {
                    values.remove(NUM_FMT_ID);
                }
                break;
            case "b":
            case "i":
            case "strike":
                values.put(VALUE, booleanText(values.getOrDefault(VALUE, TRUE)));
                break;
            case "cfvo":
                values.put("gte", booleanText(values.getOrDefault("gte", TRUE)));
                break;
            case "dataBar":
                values.put("showValue", booleanText(values.getOrDefault("showValue", TRUE)));
                values.putIfAbsent("minLength", DEFAULT_MIN);
                values.putIfAbsent("maxLength", DEFAULT_MAX);
                if (X14.equals(element.getNamespaceURI())) {
                    extendedBarDefaults(values);
                }
                break;
            case "iconSet":
                values.put("showValue", booleanText(values.getOrDefault("showValue", TRUE)));
                values.putIfAbsent("iconSet", DEFAULT_ICON_SET);
                values.put("reverse", booleanText(values.getOrDefault("reverse", "false")));
                break;
            default:
                break;
        }
        return values;
    }

    private static String booleanText(String value) {
        return TRUE.equals(value) || "1".equals(value) ? "是" : "否";
    }

    /** 省略扩展数据条属性与显式写入默认值表示相同设置。@author WangYunL */
    private static void extendedBarDefaults(Map<String, String> values) {
        values.put("border", booleanText(values.getOrDefault("border", "false")));
        values.put("gradient", booleanText(values.getOrDefault("gradient", TRUE)));
        values.put("negativeBarColorSameAsPositive", booleanText(values.getOrDefault("negativeBarColorSameAsPositive", "false")));
        values.put("negativeBarBorderColorSameAsPositive", booleanText(values.getOrDefault("negativeBarBorderColorSameAsPositive", TRUE)));
        values.putIfAbsent("direction", "context");
        values.putIfAbsent("axisPosition", "automatic");
    }

    private static String describeValue(String part, String key, String value) {
        if (VALUE.equals(key)) {
            return value;
        }
        String display = "cfvo".equals(part) && "type".equals(key) ? threshold(value) : value;
        return label(key) + " " + display;
    }

    private static String threshold(String value) {
        switch (value) {
            case "min": return "最小值";
            case "max": return "最大值";
            case "autoMin": return "自动最小值";
            case "autoMax": return "自动最大值";
            case "num": return "数值";
            case "percent": return "百分比";
            case "percentile": return "百分位";
            case "formula": return "公式";
            default: return value;
        }
    }

    private String color(Element definition) {
        try {
            XSSFColor shade = new XSSFColor(styles.getIndexedColors());
            if (definition.hasAttribute(RGB)) {
                shade.setRGB(bytes(definition.getAttribute(RGB)));
            }
            if (definition.hasAttribute(THEME)) {
                shade.setTheme(Integer.parseInt(definition.getAttribute(THEME)));
            }
            if (definition.hasAttribute(INDEXED)) {
                shade.setIndexed(Integer.parseInt(definition.getAttribute(INDEXED)));
            }
            if (definition.hasAttribute(TINT)) {
                shade.setTint(Double.parseDouble(definition.getAttribute(TINT)));
            }
            if (enabled(definition, AUTO)) {
                shade.setAuto(true);
            }
            if (workbook.getTheme() != null) {
                workbook.getTheme().inheritFromThemeAsRequired(shade);
            }
            return WorkbookCellAppearance.color(shade);
        } catch (IllegalArgumentException invalid) {
            return "颜色定义无法解析";
        }
    }

    private static byte[] bytes(String hex) {
        if (hex.length() != RGB_LENGTH && hex.length() != ARGB_LENGTH) {
            throw new IllegalArgumentException("无效的颜色长度");
        }
        byte[] result = new byte[hex.length() / 2];
        for (int i = 0; i < result.length; i++) {
            result[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), HEX_RADIX);
        }
        return result;
    }

    private static String label(String raw) {
        switch (raw) {
            case "b": return "加粗";
            case "i": return "斜体";
            case "strike": return "删除线";
            case "u": return "下划线";
            case "font": return "字体";
            case "fill": return "填充";
            case "patternFill": return "图案";
            case "gradientFill": return "渐变";
            case COLOR: return "颜色";
            case "fgColor": return "前景色";
            case "bgColor": return "背景色";
            case FILL_COLOR: return "正值颜色";
            case "borderColor": return "边框颜色";
            case "negativeFillColor": return "负值颜色";
            case "negativeBorderColor": return "负值边框颜色";
            case "axisColor": return "轴线颜色";
            case "border": return "边框";
            case "numFmt": return "数字格式";
            case FORMAT_CODE: return "格式代码";
            case "alignment": return "对齐";
            case "colorScale": return "色阶";
            case "dataBar": return "数据条";
            case "iconSet": return "图标集";
            case "cfvo": return "阈值";
            case "cfIcon": return "图标";
            case "type": return "类型";
            case "gte": return "含等值";
            case "minLength": return "最短比例";
            case "maxLength": return "最长比例";
            case "showValue": return "显示数值";
            case "reverse": return "反转顺序";
            case "gradient": return "渐变填充";
            case "direction": return "方向";
            case "axisPosition": return "轴线位置";
            case "negativeBarColorSameAsPositive": return "负值颜色与正值相同";
            case "negativeBarBorderColorSameAsPositive": return "负值边框与正值相同";
            case "f": return "公式";
            default: return raw;
        }
    }
}
