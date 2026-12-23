package com.onlyoffice.workbook.comparison.chart;

import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.apache.poi.openxml4j.opc.PackagePart;
import org.apache.poi.openxml4j.opc.PackageRelationship;
import org.apache.poi.ss.SpreadsheetVersion;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.StringJoiner;

import static com.onlyoffice.workbook.xml.WorkbookRuleXml.child;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.text;
import static com.onlyoffice.workbook.xml.WorkbookXmlParts.internal;
import static com.onlyoffice.workbook.xml.WorkbookXmlParts.related;
import static com.onlyoffice.workbook.xml.WorkbookXmlParts.relationshipId;
import static com.onlyoffice.workbook.xml.WorkbookXmlParts.root;

/** 通过 XLSX 内部绘图关系查找图表，独立读取图表定义与实际工作表位置。@author WangYunL */
final class WorkbookChartReader {
    private static final String DRAWING = "/drawing";
    private static final String CHART = "/chart";
    private static final String ABSOLUTE = "absoluteAnchor";
    private static final String ONE_CELL = "oneCellAnchor";
    private static final String TWO_CELLS = "twoCellAnchor";
    private static final String FRAME = "graphicFrame";
    private static final String SPACE = "chartSpace";
    private static final String GRAPHIC = "graphic";
    private static final String CHART_LINK = "chart";
    private static final int MILLIMETER_PRECISION = 4;
    private static final int EMU_PER_MM = 36000;
    private static final int MAX_ROW = SpreadsheetVersion.EXCEL2007.getMaxRows();
    private static final int MAX_COLUMN = SpreadsheetVersion.EXCEL2007.getMaxColumns();

    private WorkbookChartReader() {
    }

    static List<Chart> read(XSSFSheet sheet) throws IOException {
        List<Chart> charts = new ArrayList<>();
        PackagePart owner = sheet.getPackagePart();
        try {
            for (PackageRelationship relationship : owner.getRelationships()) {
                if (internal(relationship, DRAWING)) {
                    PackagePart drawing = related(owner, relationship);
                    if (drawing != null) {
                        readDrawing(drawing, sheet.getSheetName(), charts);
                    }
                }
            }
        } catch (InvalidFormatException invalid) {
            // 无效的可选绘图关系不影响已经能读取的表格内容。@author WangYunL
        }
        return charts;
    }

    private static void readDrawing(PackagePart drawing, String sheet, List<Chart> charts) throws IOException {
        Element shapes = root(drawing);
        if (shapes == null || shapes.getNamespaceURI() == null) {
            return;
        }
        String namespace = shapes.getNamespaceURI();
        for (Node node = shapes.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element && isAnchor(node.getLocalName())) {
                readAnchor(drawing, sheet, (Element) node, namespace, charts);
            }
        }
    }

    private static boolean isAnchor(String localName) {
        return TWO_CELLS.equals(localName) || ONE_CELL.equals(localName) || ABSOLUTE.equals(localName);
    }

    private static void readAnchor(PackagePart drawing, String sheet, Element anchor, String ns, List<Chart> charts) throws IOException {
        Element frame = child(anchor, ns, FRAME);
        Element link = chartLink(frame);
        if (link == null) {
            return;
        }
        String id = relationshipId(link);
        PackageRelationship relationship = drawing.getRelationship(id);
        if (!internal(relationship, CHART)) {
            return;
        }
        PackagePart part = related(drawing, relationship);
        if (part != null) {
            Element definition = root(part);
            if (definition != null && SPACE.equals(definition.getLocalName())) {
                String range = range(anchor, ns);
                String placement = placement(anchor, ns, range);
                charts.add(new Chart(sheet, range, placement, new WorkbookChartDefinition(definition), charts.size() + 1));
            }
        }
    }

    private static Element chartLink(Node frame) {
        for (Node graphic = firstChild(frame); graphic != null; graphic = graphic.getNextSibling()) {
            if (GRAPHIC.equals(graphic.getLocalName())) {
                String ns = graphic.getNamespaceURI();
                Element data = child(graphic, ns, "graphicData");
                for (Node content = firstChild(data); content != null; content = content.getNextSibling()) {
                    if (content instanceof Element && CHART_LINK.equals(content.getLocalName())) {
                        return (Element) content;
                    }
                }
            }
        }
        return null;
    }

    private static Node firstChild(Node parent) {
        return parent == null ? null : parent.getFirstChild();
    }

    private static String range(Element anchor, String ns) {
        String start = cell(child(anchor, ns, "from"), ns);
        String end = cell(child(anchor, ns, "to"), ns);
        return start.isEmpty() || end.isEmpty() || start.equals(end) ? start : start + ":" + end;
    }

    private static String cell(Element marker, String ns) {
        int row = integer(text(child(marker, ns, "row")), -1);
        int column = integer(text(child(marker, ns, "col")), -1);
        boolean validRow = row >= 0 && row < MAX_ROW;
        boolean validColumn = column >= 0 && column < MAX_COLUMN;
        return validRow && validColumn ? CellReference.convertNumToColString(column) + (row + 1) : "";
    }

    private static int integer(String source, int fallback) {
        try {
            return Integer.parseInt(source.trim());
        } catch (NumberFormatException invalid) {
            return fallback;
        }
    }

    private static String placement(Element anchor, String ns, String range) {
        StringJoiner description = new StringJoiner("\n");
        Element from = child(anchor, ns, "from");
        Element to = child(anchor, ns, "to");
        Element absolute = child(anchor, ns, "pos");
        Element size = child(anchor, ns, "ext");
        if (!range.isEmpty()) {
            description.add("锚点 · " + range);
        }
        if (from != null && to != null) {
            description.add("起点偏移 · " + offsets(from, ns)).add("终点偏移 · " + offsets(to, ns));
        } else if (from != null) {
            description.add("起点偏移 · " + offsets(from, ns));
        } else if (absolute != null) {
            description.add("绝对位置 · " + millimeters(absolute.getAttribute("x")) + " × " + millimeters(absolute.getAttribute("y")));
        }
        if (size != null) {
            description.add("尺寸 · " + millimeters(size.getAttribute("cx")) + " × " + millimeters(size.getAttribute("cy")));
        }
        return description.toString();
    }

    private static String offsets(Element marker, String ns) {
        return millimeters(text(child(marker, ns, "colOff"))) + " × " + millimeters(text(child(marker, ns, "rowOff")));
    }

    private static String millimeters(String value) {
        try {
            double size = Long.parseLong(value.trim()) / (double) EMU_PER_MM;
            return BigDecimal.valueOf(size).setScale(MILLIMETER_PRECISION, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() + " mm";
        } catch (NumberFormatException invalid) {
            return "0 mm";
        }
    }

    /** 图表显示名用于辨识，锚点及系列定义用于实际位置和配对。@author WangYunL */
    static final class Chart {
        final String sheet;
        final String range;
        final String title;
        final String name;
        final Map<String, String> fields = new LinkedHashMap<>();
        final String seriesKey;

        Chart(String sheet, String range, String placement, WorkbookChartDefinition definition, int number) {
            this.sheet = sheet;
            this.range = range;
            title = definition.title;
            name = title.isEmpty() ? "图表 " + number : title;
            fields.put("位置和尺寸", sheet + (placement.isEmpty() ? "" : "\n" + placement));
            fields.putAll(definition.fields);
            seriesKey = definition.seriesKey;
        }

        String positionKey() {
            int end = range.indexOf(':');
            String first = end < 0 ? range : range.substring(0, end);
            return first.isEmpty() ? "" : sheet.toLowerCase(Locale.ROOT) + "\0" + first;
        }

        String sheetTitleKey() {
            return title.isEmpty() ? "" : sheet.toLowerCase(Locale.ROOT) + "\0" + title;
        }
    }
}
