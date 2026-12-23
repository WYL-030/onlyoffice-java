package com.onlyoffice.workbook.inspection;

import com.onlyoffice.workbook.comparison.WorkbookComparison;
import com.onlyoffice.workbook.comparison.WorkbookTableFilters;
import com.onlyoffice.workbook.xml.WorkbookRuleXml;

import org.apache.poi.ss.usermodel.SheetVisibility;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFTable;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTDefinedName;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTDefinedNames;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/** 读取已保存的定义和表格名称，不求值、不读取外部工作簿。@author WangYunL */
final class WorkbookDefinedNameInventory {
    private static final int MAX_ROWS = 4000;
    private static final int MAX_DEFINITION_LENGTH = 2048;
    private static final int MAX_LABEL_LENGTH = 255;
    private static final String RANGE = "range";
    private static final String TABLE = "table";

    private WorkbookDefinedNameInventory() {
    }

    static Report inspect(XSSFWorkbook book, String revision) {
        WorkbookComparison.checkWorkbook(book);
        CTDefinedNames part = book.getCTWorkbook().getDefinedNames();
        List<CTDefinedName> names = part == null ? Collections.emptyList() : part.getDefinedNameList();
        int count = Math.min(names.size(), MAX_ROWS);
        List<Entry> result = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            result.add(new Entry(book, index + 1, names.get(index)));
        }
        boolean truncated = names.size() > MAX_ROWS || appendTables(book, result);
        List<String> sheets = new ArrayList<>(book.getNumberOfSheets());
        for (int index = 0; index < book.getNumberOfSheets(); index++) {
            sheets.add(book.getSheetName(index));
        }
        return new Report(revision, result, truncated, sheets);
    }

    /** 保留名称清单的顺序和序号，使用完整定义查找所有直接覆盖范围。@author WangYunL */
    static Report atCell(XSSFWorkbook book, String revision, String sheet, String address) {
        String actualSheet = book.getSheetName(WorkbookRuleXml.requireSheet(book, sheet));
        CellReference cell = WorkbookRuleXml.requireCell(address);
        Report report = inspect(book, revision);
        report.entries.removeIf(entry -> !covers(book, entry, actualSheet, cell));
        return report;
    }

    private static boolean covers(XSSFWorkbook book, Entry entry, String sheet, CellReference cell) {
        if (!RANGE.equals(entry.kind)) {
            return false;
        }
        if (TABLE.equals(entry.category)) {
            return sheet.equals(entry.sheet) && CellRangeAddress.valueOf(entry.address).isInRange(cell.getRow(), cell.getCol());
        }
        String raw = book.getCTWorkbook().getDefinedNames().getDefinedNameArray(entry.number - 1).getStringValue();
        return WorkbookNameReference.covers(book, entry.scope, WorkbookRuleXml.normalizeFormula(raw), sheet, cell);
    }

    /** 定义名称和表格名称共享清单上限，表格按工作表顺序附加。@author WangYunL */
    private static boolean appendTables(XSSFWorkbook book, List<Entry> result) {
        for (int index = 0; index < book.getNumberOfSheets(); index++) {
            XSSFSheet sheet = book.getSheetAt(index);
            for (XSSFTable table : sheet.getTables()) {
                if (result.size() == MAX_ROWS) {
                    return true;
                }
                result.add(new Entry(sheet, table, result.size() + 1, book.getSheetVisibility(index) == SheetVisibility.VISIBLE));
            }
        }
        return false;
    }

    /** 截断可展示的文字时保留完整的 Unicode 码点。@author WangYunL */
    private static String excerpt(String value, int limit) {
        if (value.length() <= limit) {
            return value;
        }
        int end = Character.isHighSurrogate(value.charAt(limit - 1)) ? limit - 1 : limit;
        return value.substring(0, end) + "…";
    }

    /** 一条记录保留作用域、定义原文及可用的原生定位目标。@author WangYunL */
    static final class Entry {
        public final int number;
        public final String name;
        public final String scope;
        public final String definition;
        public final String kind;
        public final String category;
        public final boolean hidden;
        public final boolean invalidScope;
        public final boolean clipped;
        public final String sheet;
        public final String address;
        public final boolean locatable;

        private Entry(XSSFWorkbook book, int number, CTDefinedName source) {
            this.number = number;
            name = excerpt(Objects.toString(source.getName(), ""), MAX_LABEL_LENGTH);
            category = name.regionMatches(true, 0, "_xlnm.", 0, "_xlnm.".length()) ? "built-in" : "defined";
            boolean local = source.isSetLocalSheetId();
            long index = local ? source.getLocalSheetId() : -1;
            invalidScope = local && (index < 0 || index >= book.getNumberOfSheets());
            scope = invalidScope || !local ? null : book.getSheetName((int) index);
            String formula = WorkbookRuleXml.normalizeFormula(Objects.toString(source.getStringValue(), ""));
            definition = excerpt(formula, MAX_DEFINITION_LENGTH);
            clipped = formula.length() > MAX_DEFINITION_LENGTH;
            hidden = source.getHidden();
            boolean broken = invalidScope || name.isEmpty() || formula.isEmpty() || WorkbookFormulaInspection.hasBrokenReference(formula);
            WorkbookNameReference reference = broken ? null : WorkbookNameReference.first(book, scope, formula);
            kind = broken ? "broken" : (reference == null ? "definition" : RANGE);
            sheet = reference == null ? null : reference.sheet;
            address = reference == null ? null : reference.address;
            locatable = reference != null && book.getSheetVisibility(book.getSheetIndex(sheet)) == SheetVisibility.VISIBLE;
        }

        /** 表格在整个工作簿中命名，实际定位范围属于其所在工作表。@author WangYunL */
        private Entry(XSSFSheet sheet, XSSFTable table, int number, boolean visible) {
            this.number = number;
            String displayName = Objects.toString(table.getDisplayName(), "");
            String label = displayName.isEmpty() ? Objects.toString(table.getName(), "") : displayName;
            name = excerpt(label, MAX_LABEL_LENGTH);
            scope = null;
            hidden = false;
            invalidScope = false;
            category = TABLE;
            String savedRange = Objects.toString(table.getCTTable().getRef(), "");
            CellRangeAddress area = WorkbookTableFilters.range(savedRange);
            String textual = area == null ? savedRange : area.formatAsString();
            definition = excerpt(textual, MAX_DEFINITION_LENGTH);
            clipped = textual.length() > MAX_DEFINITION_LENGTH;
            kind = area == null || name.isEmpty() ? "broken" : RANGE;
            this.sheet = sheet.getSheetName();
            address = area == null ? null : area.formatAsString();
            locatable = area != null && visible;
        }
    }

    /** 列表与只读预览沿用同一个快照版本。@author WangYunL */
    static final class Report {
        public final String revision;
        public final List<Entry> entries;
        public final boolean truncated;
        public final List<String> sheets;

        private Report(String revision, List<Entry> entries, boolean truncated, List<String> sheets) {
            this.revision = revision;
            this.entries = entries;
            this.truncated = truncated;
            this.sheets = sheets;
        }
    }
}
