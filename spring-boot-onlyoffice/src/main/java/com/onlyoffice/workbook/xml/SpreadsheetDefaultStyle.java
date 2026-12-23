package com.onlyoffice.workbook.xml;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.xmlbeans.XmlCursor;

/** 为新生成的工作簿声明 Normal 命名样式，兼容依赖这一声明的表格软件。@author WangYunL */
public final class SpreadsheetDefaultStyle {
    private static final String SHEET_NS = "http://schemas.openxmlformats.org/spreadsheetml/2006/main";

    private SpreadsheetDefaultStyle() {
    }

    /** POI 的精简架构包没有命名样式类型，复用工作簿自带的第一个基础样式。@author WangYunL */
    public static void addToNewWorkbook(XSSFWorkbook workbook) {
        try (XmlCursor cursor = workbook.getStylesSource().getCTStylesheet().newCursor()) {
            cursor.toEndToken();
            cursor.beginElement("cellStyles", SHEET_NS);
            cursor.insertAttributeWithValue("count", "1");
            cursor.beginElement("cellStyle", SHEET_NS);
            cursor.insertAttributeWithValue("name", "Normal");
            cursor.insertAttributeWithValue("xfId", "0");
            cursor.insertAttributeWithValue("builtinId", "0");
        }
    }
}
