package com.onlyoffice.workbook.inspection;

import com.onlyoffice.workbook.comparison.WorkbookComparison;
import com.onlyoffice.workbook.inspection.validation.WorkbookValidationInventory;
import com.onlyoffice.workbook.xml.WorkbookRuleXml;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.SheetVisibility;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFName;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/** 读取单元格显式链接和静态函数声明，内部地址只在源工作簿内解析。@author WangYunL */
final class WorkbookHyperlinkInventory {
    private static final int MAX_LINKS = 2000;
    private static final int MAX_TEXT = 500;
    private static final Pattern NAME = Pattern.compile("[\\p{L}_\\\\][\\p{L}\\p{N}_.\\\\]{0,254}");

    private WorkbookHyperlinkInventory() {
    }

    static Report inspect(XSSFWorkbook book, String revision) {
        return inspect(book, new Report(revision, "", ""), entry -> true);
    }

    /** 目标反查在输出截断前扫描各来源表，区域内任一格均可命中。@author WangYunL */
    static Report incoming(XSSFWorkbook book, String revision, String sheet, String address) {
        String target = book.getSheetName(WorkbookRuleXml.requireSheet(book, sheet));
        CellReference cell = WorkbookRuleXml.requireCell(address);
        return inspect(book, new Report(revision, target, cell.formatAsString()), entry -> pointsTo(entry, target, cell));
    }

    private static boolean pointsTo(Entry entry, String sheet, CellReference cell) {
        return sheet.equals(entry.targetSheet) && !entry.targetRange.isEmpty()
            && WorkbookRuleXml.contains(CellRangeAddress.valueOf(entry.targetRange), cell.getRow(), cell.getCol());
    }

    private static Report inspect(XSSFWorkbook book, Report report, Predicate<Entry> include) {
        WorkbookComparison.checkWorkbook(book);
        for (int index = 0; index < book.getNumberOfSheets(); index++) {
            report.sheets.add(book.getSheetName(index));
        }
        for (int index = 0; index < book.getNumberOfSheets(); index++) {
            XSSFSheet sheet = book.getSheetAt(index);
            SheetVisibility visibility = book.getSheetVisibility(index);
            for (WorkbookHyperlinkReader.Definition link : WorkbookHyperlinkReader.read(sheet).values()) {
                if (!append(report, new Entry(book, sheet.getSheetName(), visibility, link), include)) {
                    report.truncated = true;
                    return report;
                }
            }
            if (!appendFormulas(book, report, sheet, visibility, include)) {
                report.truncated = true;
                return report;
            }
        }
        return report;
    }

    private static boolean append(Report report, Entry entry, Predicate<Entry> include) {
        if (!include.test(entry)) {
            return true;
        }
        if (report.entries.size() == MAX_LINKS) {
            return false;
        }
        report.entries.add(entry);
        return true;
    }

    /** 只遍历已保存单元格：数组或共享公式仅报告实际保存调用的格。@author WangYunL */
    private static boolean appendFormulas(XSSFWorkbook book, Report report, XSSFSheet sheet, SheetVisibility visibility,
                                          Predicate<Entry> include) {
        for (Row row : sheet) {
            for (Cell cell : row) {
                if (cell.getCellType() != CellType.FORMULA) {
                    continue;
                }
                WorkbookHyperlinkReader.Definition link = WorkbookHyperlinkFormula.read((XSSFCell) cell);
                if (link != null && !append(report, new Entry(book, sheet.getSheetName(), visibility, link), include)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static WorkbookNameReference resolve(XSSFWorkbook book, String owner, String location) {
        if (location.length() > MAX_TEXT || location.isEmpty()) {
            return null;
        }
        String reference = location.startsWith("#") ? location.substring(1) : location;
        WorkbookNameReference direct = WorkbookNameReference.hyperlink(book, owner, reference);
        if (direct != null || !NAME.matcher(reference).matches()) {
            return direct;
        }
        XSSFName global = null;
        int localIndex = book.getSheetIndex(owner);
        for (XSSFName name : book.getNames(reference)) {
            if (name.getSheetIndex() == localIndex) {
                return definedRange(book, owner, name);
            }
            if (name.getSheetIndex() < 0) {
                global = name;
            }
        }
        return global == null ? null : definedRange(book, null, global);
    }

    private static WorkbookNameReference definedRange(XSSFWorkbook book, String scope, XSSFName name) {
        String formula = name.getRefersToFormula();
        return formula == null || formula.length() > MAX_TEXT ? null
            : WorkbookNameReference.direct(book, scope, WorkbookRuleXml.normalizeFormula(formula));
    }

    private static String label(Map<String, String> attributes, String key) {
        return WorkbookValidationInventory.excerpt(attributes.getOrDefault(key, ""), MAX_TEXT);
    }

    /** 来源与内部目标各自保留工作表与坐标，外部位置只作为文本。@author WangYunL */
    static final class Entry {
        public final String sheet;
        public final String visibility;
        public final String range;
        public final String anchor;
        public final String type;
        public final String settings;
        public final String source;
        public final boolean locatable;
        public final String targetSheet;
        public final String targetAnchor;
        public final String targetRange;
        public final boolean targetLocatable;
        public final String addressSourceSheet;
        public final String addressSourceCell;
        public final boolean addressSourceLocatable;

        Entry(XSSFWorkbook book, String sheet, SheetVisibility visibility, WorkbookHyperlinkReader.Definition link) {
            this.sheet = sheet;
            this.visibility = visibility.name();
            range = link.range.formatAsString();
            anchor = WorkbookRuleXml.navigationCell(range);
            locatable = visibility == SheetVisibility.VISIBLE;
            Map<String, String> fields = link.properties;
            source = fields.containsKey(WorkbookHyperlinkFormula.SOURCE_FORMULA) ? "HYPERLINK 公式" : "插入链接";
            addressSourceSheet = fields.getOrDefault(WorkbookHyperlinkFormula.ADDRESS_SHEET, "");
            addressSourceCell = fields.getOrDefault(WorkbookHyperlinkFormula.ADDRESS_CELL, "");
            addressSourceLocatable = !addressSourceCell.isEmpty()
                && book.getSheetVisibility(book.getSheetIndex(addressSourceSheet)) == SheetVisibility.VISIBLE;
            String kind = fields.get(WorkbookHyperlinkReader.KIND);
            boolean internal = WorkbookHyperlinkReader.INTERNAL.equals(kind);
            WorkbookNameReference target = internal ? resolve(book, sheet, fields.getOrDefault(WorkbookHyperlinkReader.LOCATION, "")) : null;
            targetSheet = target == null ? "" : target.sheet;
            targetRange = target == null ? "" : target.address;
            targetAnchor = target == null ? "" : WorkbookRuleXml.navigationCell(target.address);
            targetLocatable = target != null && book.getSheetVisibility(book.getSheetIndex(targetSheet)) == SheetVisibility.VISIBLE;
            type = linkType(kind, target, targetLocatable);
            String url = label(fields, WorkbookHyperlinkReader.LINK_TARGET);
            String location = label(fields, WorkbookHyperlinkReader.LOCATION);
            settings = String.join("\n", url, location, label(fields, "显示文字"), label(fields, "提示"),
                label(fields, WorkbookHyperlinkFormula.SOURCE_FORMULA)).trim();
        }

        private static String linkType(String kind, WorkbookNameReference target, boolean visible) {
            if (!WorkbookHyperlinkReader.INTERNAL.equals(kind)) {
                return kind;
            }
            if (target == null) {
                return "内部目标待核对";
            }
            return visible ? "工作簿内链接" : "目标工作表隐藏";
        }
    }

    /** 定位和导出均沿用该次检查对应的文件版本。@author WangYunL */
    static final class Report {
        public final String revision;
        public final String lookupSheet;
        public final String address;
        public final List<String> sheets = new ArrayList<>();
        public final List<Entry> entries = new ArrayList<>();
        public boolean truncated;

        Report(String revision, String lookupSheet, String address) {
            this.revision = revision;
            this.lookupSheet = lookupSheet;
            this.address = address;
        }
    }
}
