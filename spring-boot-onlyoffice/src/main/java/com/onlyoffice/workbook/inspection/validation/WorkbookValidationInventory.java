package com.onlyoffice.workbook.inspection.validation;

import com.onlyoffice.workbook.comparison.WorkbookComparison;
import com.onlyoffice.workbook.xml.WorkbookRuleXml;

import org.apache.poi.ss.usermodel.SheetVisibility;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 只读交付工作簿中保存的数据验证规则和范围。@author WangYunL */
public final class WorkbookValidationInventory {
    private static final int MAX_RULES = 2000;
    private static final int MAX_ADDRESS = 512;
    private static final int MAX_SETTINGS = 1800;

    private WorkbookValidationInventory() {
    }

    public static Report inspect(XSSFWorkbook book, String revision) {
        return inspect(book, revision, -1, null);
    }

    /** 反查在输出限额和节选之前匹配真实保存的范围。@author WangYunL */
    public static Report atCell(XSSFWorkbook book, String revision, String sheet, String address) {
        return inspect(book, revision, WorkbookRuleXml.requireSheet(book, sheet), WorkbookRuleXml.requireCell(address));
    }

    private static Report inspect(XSSFWorkbook book, String revision, int selectedSheet, CellReference cell) {
        WorkbookComparison.checkWorkbook(book);
        List<Entry> entries = new ArrayList<>();
        List<String> names = new ArrayList<>(book.getNumberOfSheets());
        for (int sheet = 0; sheet < book.getNumberOfSheets(); sheet++) {
            names.add(book.getSheetName(sheet));
        }
        int firstSheet = selectedSheet < 0 ? 0 : selectedSheet;
        int lastSheet = selectedSheet < 0 ? names.size() : selectedSheet + 1;
        String address = cell == null ? "" : cell.formatAsString();
        for (int sheet = firstSheet; sheet < lastSheet; sheet++) {
            WorkbookDataValidationReader saved = WorkbookDataValidationReader.read(book.getSheetAt(sheet));
            Set<List<List<String>>> seen = new HashSet<>();
            String name = names.get(sheet);
            String visibility = book.getSheetVisibility(sheet).name();
            for (WorkbookDataValidationReader.Rule rule : saved.rules) {
                if (!WorkbookRuleXml.covers(rule.scope, cell) || !seen.add(Arrays.asList(rule.scope, rule.fingerprint))) {
                    continue;
                }
                if (entries.size() == MAX_RULES) {
                    return new Report(revision, names, address, entries, true);
                }
                entries.add(new Entry(name, visibility, rule, saved.promptsDisabled, address));
            }
        }
        return new Report(revision, names, address, entries, false);
    }

    /** 文本过长时显式标明节选，不截断 Unicode 代理对。@author WangYunL */
    public static String excerpt(String value, int limit) {
        if (value.length() <= limit) {
            return value;
        }
        int end = Character.isHighSurrogate(value.charAt(limit - 1)) ? limit - 1 : limit;
        return value.substring(0, end) + "…";
    }

    /** 保存来源工作表和规则首格供只读定位。@author WangYunL */
    static final class Entry {
        public final String sheet;
        public final String visibility;
        public final String range;
        public final String anchor;
        public final String type;
        public final String settings;
        public final boolean promptsDisabled;
        public final boolean locatable;

        Entry(String sheet, String visibility, WorkbookDataValidationReader.Rule rule, boolean promptsDisabled, String address) {
            this.sheet = sheet;
            this.visibility = visibility;
            range = excerpt(rule.address, MAX_ADDRESS);
            anchor = address.isEmpty() ? WorkbookRuleXml.navigationCell(rule.address) : address;
            type = excerpt(rule.type, MAX_ADDRESS);
            settings = excerpt(String.join("\n", rule.settings), MAX_SETTINGS);
            this.promptsDisabled = promptsDisabled;
            locatable = SheetVisibility.VISIBLE.name().equals(visibility) && !anchor.isEmpty();
        }
    }

    /** 清单与定位配置使用相同的快照版本。@author WangYunL */
    public static final class Report {
        public final String revision;
        public final List<String> sheets;
        public final String address;
        public final List<Entry> entries;
        public final boolean truncated;

        Report(String revision, List<String> sheets, String address, List<Entry> entries, boolean truncated) {
            this.revision = revision;
            this.sheets = sheets;
            this.address = address;
            this.entries = entries;
            this.truncated = truncated;
        }
    }
}
