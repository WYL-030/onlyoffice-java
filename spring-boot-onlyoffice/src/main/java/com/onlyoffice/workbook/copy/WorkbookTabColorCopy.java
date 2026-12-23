package com.onlyoffice.workbook.copy;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.workbook.comparison.WorkbookComparisonSource;

import org.apache.poi.xssf.usermodel.XSSFChartSheet;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTColor;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTSheetPr;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTWorksheet;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** 批量设置普通工作表标签颜色，只改动所选工作表的属性。@author WangYunL */
public final class WorkbookTabColorCopy {
    private static final int MAX_CHANGES = 20;
    private static final int CHANNELS = 3;
    private static final int OPAQUE = 255;
    private static final int HEX_BASE = 16;
    private static final String OPERATION = "工作表标签颜色副本";
    private static final Pattern RGB = Pattern.compile("#[0-9A-Fa-f]{6}");

    private WorkbookTabColorCopy() {
    }

    public static String write(WorkbookComparisonSource source, JsonNode choices, Path output) throws IOException {
        XSSFWorkbook workbook = source.workbook;
        WorkbookWorksheetCopies.requireUnsigned(workbook, OPERATION);
        if (workbook.isStructureLocked()) {
            throw invalid("工作簿结构已保护，请先解除保护");
        }
        if (!choices.isArray() || choices.isEmpty() || choices.size() > MAX_CHANGES) {
            throw invalid("请选择 1 至 20 张工作表设置标签颜色");
        }
        Set<Integer> chosen = new HashSet<>();
        Map<String, XSSFSheet> parts = new HashMap<>(choices.size());
        Map<XSSFSheet, String> colors = new HashMap<>(choices.size());
        for (JsonNode choice : choices) {
            int index = index(choice.path("sheet"), workbook.getNumberOfSheets());
            if (!chosen.add(index)) {
                throw invalid("工作表编号不能重复");
            }
            XSSFSheet sheet = workbook.getSheetAt(index);
            if (sheet instanceof XSSFChartSheet) {
                throw invalid("此操作仅支持普通工作表");
            }
            String color = color(choice.path("color"));
            TabColor before = inspect(sheet);
            String beforeExplicitColor = before == null ? null : before.rgb;
            boolean changed = color == null ? before != null : !color.equals(beforeExplicitColor);
            if (changed) {
                parts.put(WorkbookWorksheetCopies.partName(sheet), sheet);
                colors.put(sheet, color);
            }
        }
        if (parts.isEmpty()) {
            throw invalid("工作表标签颜色没有变化");
        }
        WorkbookWorksheetCopies.write(source.snapshot, output, parts, OPERATION, (sheet, copy) -> apply(copy, colors.get(sheet)));
        String name = source.document().getName();
        return name.substring(0, name.lastIndexOf('.')) + "-" + OPERATION + ".xlsx";
    }

    private static int index(JsonNode number, int sheetCount) {
        int value = number.asInt(-1);
        if (!number.isIntegralNumber() || !number.canConvertToInt() || value < 0 || value >= sheetCount) {
            throw invalid("工作表编号超出原稿范围");
        }
        return value;
    }

    private static String color(JsonNode value) {
        if (value.isNull()) {
            return null;
        }
        if (!value.isTextual() || !RGB.matcher(value.textValue()).matches()) {
            throw invalid("颜色须为 #RRGGBB 或清除");
        }
        return value.textValue().toUpperCase(Locale.ROOT);
    }

    /** 直接 RGB 与主题、索引等引用色分别展示。@author WangYunL */
    public static TabColor inspect(XSSFSheet sheet) {
        if (sheet instanceof XSSFChartSheet) {
            return null;
        }
        CTSheetPr properties = sheet.getCTWorksheet().getSheetPr();
        if (properties == null || !properties.isSetTabColor()) {
            return null;
        }
        CTColor color = properties.getTabColor();
        byte[] rgb = color.getRgb();
        if (rgb == null || rgb.length < CHANNELS || Double.compare(color.getTint(), 0) != 0) {
            return new TabColor("");
        }
        int index = rgb.length - CHANNELS;
        return new TabColor(String.format(Locale.ROOT, "#%02X%02X%02X", rgb[index], rgb[index + 1], rgb[index + 2]));
    }

    private static void apply(CTWorksheet sheet, String color) {
        CTSheetPr properties = sheet.isSetSheetPr() ? sheet.getSheetPr() : sheet.addNewSheetPr();
        if (color == null) {
            properties.unsetTabColor();
            return;
        }
        int rgb = Integer.parseInt(color.substring(1), HEX_BASE);
        CTColor setting = CTColor.Factory.newInstance();
        setting.setRgb(java.nio.ByteBuffer.allocate(Integer.BYTES).putInt(rgb | (OPAQUE << (Byte.SIZE * CHANNELS))).array());
        properties.setTabColor(setting);
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    /** 未保存的标签色由空对象区分，引用型标签色不推测实际色值。@author WangYunL */
    public static final class TabColor {
        public final String rgb;

        private TabColor(String rgb) {
            this.rgb = rgb;
        }
    }
}
