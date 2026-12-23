package com.onlyoffice.workbook.print;

import com.onlyoffice.workbook.comparison.WorkbookComparisonCell;
import com.onlyoffice.workbook.comparison.WorkbookComparisonResult;

import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.StringJoiner;

import static com.onlyoffice.workbook.xml.WorkbookRuleXml.XLSX;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.attribute;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.child;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.enabled;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.text;

/** 对照工作表保存的打印布局，计算分页和输出仍由文档服务完成。@author WangYunL */
public final class WorkbookPrintSettings {
    static final String KIND = "print-settings";
    private static final String DEFAULT = "默认";
    private static final String AUTO = "自动";
    private static final String NONE = "无内容";
    private static final String INHERITED = "沿用常规页";
    private static final String EVEN = "differentOddEven";
    private static final String FIRST = "differentFirst";
    private static final String ALIGN = "alignWithMargins";
    private static final String SCALE = "scaleWithDoc";
    private static final String FIT = "fitToPage";
    private final Map<String, String> groups = new LinkedHashMap<>();
    private final WorkbookPrintBreaks rowBreaks;
    private final WorkbookPrintBreaks columnBreaks;

    private WorkbookPrintSettings(XSSFSheet sheet) {
        Node root = sheet.getCTWorksheet().getDomNode();
        Element setup = child(root, XLSX, "pageSetup");
        Element sheetOptions = child(child(root, XLSX, "sheetPr"), XLSX, "pageSetUpPr");
        Element margins = child(root, XLSX, "pageMargins");
        Element options = child(root, XLSX, "printOptions");
        groups.put("纸张与方向", paper(setup));
        groups.put("页边距", margins(margins, options));
        groups.put("打印缩放", scaling(sheetOptions, setup));
        groups.put("打印顺序与页码", pagination(setup));
        groups.put("打印内容与输出", printOptions(options, setup));
        headers(child(root, XLSX, "headerFooter"));
        rowBreaks = new WorkbookPrintBreaks(child(root, XLSX, "rowBreaks"), true);
        columnBreaks = new WorkbookPrintBreaks(child(root, XLSX, "colBreaks"), false);
    }

    public static void compare(WorkbookComparisonResult result, WorkbookComparisonResult.SheetPair pair, XSSFSheet left, XSSFSheet right) {
        WorkbookPrintSettings before = new WorkbookPrintSettings(left);
        WorkbookPrintSettings after = new WorkbookPrintSettings(right);
        before.groups.forEach((label, value) -> {
            String revised = after.groups.get(label);
            if (!value.equals(revised)) {
                result.add(pair, KIND, null, label, WorkbookComparisonCell.structure(value), WorkbookComparisonCell.structure(revised));
            }
        });
        breaks(result, pair, "手动行分页", before.rowBreaks, after.rowBreaks);
        breaks(result, pair, "手动列分页", before.columnBreaks, after.columnBreaks);
    }

    /** 单表检查复用对照页的纸型、缩放和手动分页解释。@author WangYunL */
    static Map<String, String> describe(XSSFSheet sheet) {
        WorkbookPrintSettings settings = new WorkbookPrintSettings(sheet);
        settings.groups.put("手动行分页", settings.rowBreaks.describe());
        settings.groups.put("手动列分页", settings.columnBreaks.describe());
        return settings.groups;
    }

    private static void breaks(WorkbookComparisonResult result, WorkbookComparisonResult.SheetPair pair, String label,
                               WorkbookPrintBreaks before, WorkbookPrintBreaks after) {
        if (!before.same(after)) {
            WorkbookComparisonResult.RangeLocation range = new WorkbookComparisonResult.RangeLocation(
                before.firstDifference(after), after.firstDifference(before));
            result.addRange(pair, KIND, label, WorkbookComparisonCell.structure(before.describe()),
                WorkbookComparisonCell.structure(after.describe()), range);
        }
    }

    private static String paper(Element setup) {
        StringJoiner values = new StringJoiner("\n");
        values.add("纸型 · " + paperName(value(setup, "paperSize", "")));
        values.add("方向 · " + orientation(value(setup, "orientation", "default")));
        String width = value(setup, "paperWidth", "");
        String height = value(setup, "paperHeight", "");
        if (!width.isEmpty() || !height.isEmpty()) {
            values.add("自定义宽高 · " + width + " × " + height + " " + value(setup, "paperUnits", ""));
        }
        return values.toString();
    }

    private static String margins(Element margins, Element options) {
        StringJoiner values = new StringJoiner("\n");
        values.add("上 · " + margin(margins, "top") + "    下 · " + margin(margins, "bottom"));
        values.add("左 · " + margin(margins, "left") + "    右 · " + margin(margins, "right"));
        values.add("页眉 · " + margin(margins, "header") + "    页脚 · " + margin(margins, "footer"));
        values.add("水平居中 · " + yesNo(setting(options, "horizontalCentered", false)));
        values.add("垂直居中 · " + yesNo(setting(options, "verticalCentered", false)));
        return values.toString();
    }

    private static String margin(Element margins, String field) {
        String stored = value(margins, field, "");
        if (stored.isEmpty()) {
            return DEFAULT;
        }
        try {
            double number = Double.parseDouble(stored);
            return Double.isFinite(number) ? BigDecimal.valueOf(number).stripTrailingZeros().toPlainString() + " 英寸" : stored;
        } catch (NumberFormatException invalid) {
            return stored;
        }
    }

    /** 只比较实际启用的缩放方式，保留另一方式的历史数值不会重复产生差异。@author WangYunL */
    private static String scaling(Element properties, Element setup) {
        if (setting(properties, FIT, false)) {
            return "按页缩放\n宽度 · " + pages(value(setup, "fitToWidth", "1"))
                + "\n高度 · " + pages(value(setup, "fitToHeight", "1"));
        }
        return "固定比例 · " + value(setup, "scale", "100") + "%";
    }

    private static String pagination(Element setup) {
        String order = value(setup, "pageOrder", "downThenOver");
        String first = setting(setup, "useFirstPageNumber", false) ? value(setup, "firstPageNumber", "1") : AUTO;
        return "分页顺序 · " + pageOrder(order) + "\n起始页码 · " + first;
    }

    private static String printOptions(Element options, Element setup) {
        StringJoiner values = new StringJoiner("\n");
        values.add("打印网格线 · " + yesNo(setting(options, "gridLines", false)));
        values.add("打印行列编号 · " + yesNo(setting(options, "headings", false)));
        values.add("黑白打印 · " + yesNo(setting(setup, "blackAndWhite", false)));
        values.add("草稿质量 · " + yesNo(setting(setup, "draft", false)));
        values.add("批注 · " + commentMode(value(setup, "cellComments", "none")));
        values.add("错误值 · " + errorMode(value(setup, "errors", "displayed")));
        values.add("份数 · " + value(setup, "copies", "1"));
        values.add("横向分辨率 · " + value(setup, "horizontalDpi", "打印机默认")
            + "    纵向分辨率 · " + value(setup, "verticalDpi", "打印机默认"));
        return values.toString();
    }

    private void headers(Element header) {
        boolean even = setting(header, EVEN, false);
        boolean first = setting(header, FIRST, false);
        groups.put("页眉页脚选项", "奇偶页不同 · " + yesNo(even) + "\n首页不同 · " + yesNo(first)
            + "\n与页边距对齐 · " + yesNo(setting(header, ALIGN, true))
            + "\n随工作表缩放 · " + yesNo(setting(header, SCALE, true)));
        groups.put("常规页页眉页脚", headerContent(header, "odd"));
        groups.put("偶数页页眉页脚", even ? headerContent(header, "even") : INHERITED);
        groups.put("首页页眉页脚", first ? headerContent(header, "first") : INHERITED);
    }

    private static String headerContent(Element header, String prefix) {
        String head = text(child(header, XLSX, prefix + "Header"));
        String foot = text(child(header, XLSX, prefix + "Footer"));
        return "页眉 · " + (head.isEmpty() ? NONE : head) + "\n页脚 · " + (foot.isEmpty() ? NONE : foot);
    }

    private static boolean setting(Element element, String name, boolean fallback) {
        return element == null || !element.hasAttribute(name) ? fallback : enabled(element, name);
    }

    private static String value(Element element, String name, String fallback) {
        return element == null ? fallback : attribute(element, name, fallback);
    }

    private static String yesNo(boolean value) {
        return value ? "是" : "否";
    }

    private static String pages(String count) {
        return "0".equals(count) ? AUTO : count + " 页";
    }

    private static String pageOrder(String order) {
        switch (order) {
            case "overThenDown": return "先横向后纵向";
            case "downThenOver": return "先纵向后横向";
            default: return order;
        }
    }

    private static String paperName(String code) {
        switch (code) {
            case "": return DEFAULT;
            case "1": return "US Letter";
            case "3": return "Tabloid";
            case "4": return "Ledger";
            case "5": return "US Legal";
            case "7": return "Executive";
            case "8": return "A3";
            case "9": return "A4";
            case "11": return "A5";
            case "12": return "B4 (JIS)";
            case "13": return "B5 (JIS)";
            case "27": return "DL 信封";
            case "28": return "C5 信封";
            case "70": return "A6";
            default: return "纸型编号 " + code;
        }
    }

    private static String orientation(String direction) {
        switch (direction) {
            case "landscape": return "横向";
            case "portrait": return "纵向";
            case "default": return DEFAULT;
            default: return direction;
        }
    }

    private static String commentMode(String comment) {
        switch (comment) {
            case "none": return "不打印";
            case "asDisplayed": return "按显示方式打印";
            case "atEnd": return "在表尾打印";
            default: return comment;
        }
    }

    private static String errorMode(String errors) {
        switch (errors) {
            case "displayed": return "按原样显示";
            case "blank": return "留空";
            case "dash": return "显示短横线";
            case "NA": return "显示 #N/A";
            default: return errors;
        }
    }
}
