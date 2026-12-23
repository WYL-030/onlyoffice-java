package com.onlyoffice.workbook.inspection;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.onlyoffice.workbook.comparison.WorkbookComparisonCell;
import com.onlyoffice.workbook.comparison.WorkbookTableFilters;
import com.onlyoffice.workbook.xml.WorkbookRuleXml;
import com.onlyoffice.workbook.xml.WorkbookXmlParts;

import org.apache.poi.openxml4j.opc.PackageRelationship;
import org.apache.poi.openxml4j.opc.TargetMode;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.w3c.dom.Element;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.StringJoiner;

/** 读取工作表保存的链接声明和包关系，将目标当作文本处理。@author WangYunL */
public final class WorkbookHyperlinkReader {
    private static final String HYPERLINK_NODE = "hyperlink";
    private static final String HYPERLINK_RELATION = "/hyperlink";
    static final String KIND = "类型";
    static final String INTERNAL = "工作簿内链接";
    static final String EXTERNAL = "外部链接";
    static final String MISSING = "链接关系缺失";
    static final String LINK_TARGET = "链接目标";
    static final String LOCATION = "跳转位置";

    private WorkbookHyperlinkReader() {
    }

    public static Map<String, Definition> read(XSSFSheet sheet) {
        if (sheet == null) {
            return Collections.emptyMap();
        }
        Element hyperlinks = WorkbookRuleXml.child(sheet.getCTWorksheet().getDomNode(), "hyperlinks");
        Map<String, Definition> byAddress = new LinkedHashMap<>();
        for (Element element : WorkbookRuleXml.children(hyperlinks, HYPERLINK_NODE)) {
            CellRangeAddress range = WorkbookTableFilters.range(element.getAttribute("ref"));
            if (range != null) {
                byAddress.putIfAbsent(range.formatAsString(), new Definition(range, properties(sheet, element)));
            }
        }
        return byAddress;
    }

    private static Map<String, String> properties(XSSFSheet sheet, Element element) {
        Map<String, String> properties = new LinkedHashMap<>();
        String id = WorkbookXmlParts.relationshipId(element);
        if (id.isEmpty()) {
            properties.put(KIND, INTERNAL);
        } else {
            PackageRelationship relation = sheet.getPackagePart().getRelationship(id);
            if (relation == null || !relation.getRelationshipType().endsWith(HYPERLINK_RELATION)) {
                properties.put(KIND, MISSING);
            } else {
                properties.put(KIND, relation.getTargetMode() == TargetMode.EXTERNAL ? EXTERNAL : "包内链接");
                properties.put(LINK_TARGET, relation.getTargetURI().toString());
            }
        }
        copy(properties, element, "location", LOCATION);
        copy(properties, element, "display", "显示文字");
        copy(properties, element, "tooltip", "提示");
        return Collections.unmodifiableMap(properties);
    }

    private static void copy(Map<String, String> properties, Element element, String attribute, String label) {
        String value = element.getAttribute(attribute);
        if (!value.isEmpty()) {
            properties.put(label, value);
        }
    }

    /** 坐标用于定位，属性用于判断链接内容是否相同。@author WangYunL */
    public static final class Definition {
        /** 超链接覆盖的单元格区域，仅供内部处理，不写入 JSON。@author WangYunL 2026-12-23 */
        @JsonIgnore
        public final CellRangeAddress range;
        @JsonIgnore
        public final Map<String, String> properties;

        Definition(CellRangeAddress range, Map<String, String> properties) {
            this.range = range;
            this.properties = properties;
        }

        public WorkbookComparisonCell cell() {
            StringJoiner text = new StringJoiner("\n");
            properties.forEach((label, value) -> text.add(label + " · " + value));
            return WorkbookComparisonCell.structure(text.toString());
        }
    }
}
