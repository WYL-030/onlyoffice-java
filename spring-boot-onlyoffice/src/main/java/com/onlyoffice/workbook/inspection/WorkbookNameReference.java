package com.onlyoffice.workbook.inspection;

import com.fasterxml.jackson.annotation.JsonIgnore;

import org.apache.poi.ss.SpreadsheetVersion;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 从直接引用中解析内部绝对地址，工作簿中的计算式和外部源不参与定位。@author WangYunL */
public final class WorkbookNameReference {
    private static final String COLUMN = "\\$[A-Za-z]{1,3}";
    private static final String ROW = "\\$[1-9][0-9]{0,6}";
    private static final String CELL = COLUMN + ROW;
    private static final String TABLE = "(?:'((?:[^'\\[\\]:]|''){1,62})'|([^!\\[\\]':\\s,();=]{1,31}))!";
    private static final Pattern DIRECT = Pattern.compile("(?:" + TABLE + ")?(" + CELL + "(?::" + CELL + ")?|" +
        COLUMN + ":" + COLUMN + "|" + ROW + ":" + ROW + ")");
    private static final String LINK_CELL = "\\$?[A-Za-z]{1,3}\\$?[1-9][0-9]{0,6}";
    private static final Pattern LINK_AREA = Pattern.compile("(?:" + TABLE + ")?(" + LINK_CELL + "(?::" + LINK_CELL + ")?)");
    private static final String FORMULA_SHEET = "(?:'((?:[^'\\[\\]:]|''){1,62})'|([\\p{L}\\p{N}_.]{1,31}))!";
    private static final Pattern FORMULA_CELL = Pattern.compile("(?:" + FORMULA_SHEET + ")?(" + LINK_CELL + ")");
    private static final Pattern COLUMN_RANGE = Pattern.compile("[A-Z]{1,3}:[A-Z]{1,3}");
    private static final String LAST_COLUMN = SpreadsheetVersion.EXCEL2007.getLastColumnName();
    private static final int LAST_ROW = SpreadsheetVersion.EXCEL2007.getMaxRows();
    /** 定义名称引用的工作表，仅供内部处理，不写入 JSON。@author WangYunL 2026-12-23 */
    @JsonIgnore
    public final String sheet;
    @JsonIgnore
    public final String address;

    private WorkbookNameReference(String sheet, String address) {
        this.sheet = sheet;
        this.address = address;
    }

    public static WorkbookNameReference first(XSSFWorkbook workbook, String scope, String definition) {
        return select(workbook, scope, definition, null, null);
    }

    /** 多区域定义须全部有效，且至少一个区域覆盖查询单元格。@author WangYunL */
    static boolean covers(XSSFWorkbook workbook, String scope, String definition, String sheet, CellReference cell) {
        return select(workbook, scope, definition, sheet, cell) != null;
    }

    private static WorkbookNameReference select(XSSFWorkbook workbook, String scope, String definition, String sheet,
                                                CellReference cell) {
        WorkbookNameReference first = null;
        for (String part : union(definition)) {
            WorkbookNameReference target = direct(workbook, scope, part.trim());
            if (target == null) {
                return null;
            }
            boolean matches = cell == null || target.contains(sheet, cell);
            if (first == null && matches) {
                first = target;
            }
        }
        return first;
    }

    /** 直接判断区域边界，整行和整列引用无需遍历其中的单元格。@author WangYunL */
    private boolean contains(String name, CellReference cell) {
        return sheet.equals(name) && CellRangeAddress.valueOf(address).isInRange(cell.getRow(), cell.getCol());
    }

    /** 解析单个内部绝对区域，供不允许多区域或动态计算的检查使用。@author WangYunL */
    public static WorkbookNameReference direct(XSSFWorkbook workbook, String scope, String part) {
        return range(workbook, scope, DIRECT.matcher(part));
    }

    /** 超链接的位置是静态地址，可使用未带美元符号的 A1 形式。@author WangYunL */
    static WorkbookNameReference hyperlink(XSSFWorkbook workbook, String scope, String part) {
        return range(workbook, scope, LINK_AREA.matcher(part));
    }

    /** 公式参数仅接受单格地址，含运算符的表名必须使用表格公式的引号。@author WangYunL */
    static WorkbookNameReference formulaCell(XSSFWorkbook workbook, String scope, String part) {
        return range(workbook, scope, FORMULA_CELL.matcher(part));
    }

    private static WorkbookNameReference range(XSSFWorkbook workbook, String scope, Matcher match) {
        if (!match.matches()) {
            return null;
        }
        String quoted = match.group(1);
        String named = quoted == null ? match.group(2) : quoted.replace("''", "'");
        String sheetName = named == null ? scope : named;
        XSSFSheet sheet = sheetName == null ? null : workbook.getSheet(sheetName);
        if (sheet == null) {
            return null;
        }
        String coordinates = match.group(3).replace("$", "").toUpperCase(Locale.ROOT);
        try {
            CellRangeAddress range = CellRangeAddress.valueOf(expand(coordinates));
            range.validate(SpreadsheetVersion.EXCEL2007);
            return new WorkbookNameReference(sheet.getSheetName(), range.formatAsString());
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    private static String expand(String coordinates) {
        int end = coordinates.indexOf(':');
        if (Character.isDigit(coordinates.charAt(0))) {
            return "A" + coordinates.substring(0, end) + ":" + LAST_COLUMN + coordinates.substring(end + 1);
        }
        if (COLUMN_RANGE.matcher(coordinates).matches()) {
            return coordinates.substring(0, end) + "1:" + coordinates.substring(end + 1) + LAST_ROW;
        }
        return coordinates;
    }

    /** 单引号工作表名中的逗号属于表名，双单引号转义不改变范围边界。@author WangYunL */
    private static List<String> union(String definition) {
        List<String> areas = new ArrayList<>();
        int start = 0;
        boolean quoted = false;
        for (int i = 0; i < definition.length(); i++) {
            char next = definition.charAt(i);
            if (next == '\'') {
                quoted = !quoted;
            } else if (next == ',' && !quoted) {
                areas.add(definition.substring(start, i));
                start = i + 1;
            }
        }
        areas.add(definition.substring(start));
        return areas;
    }
}
