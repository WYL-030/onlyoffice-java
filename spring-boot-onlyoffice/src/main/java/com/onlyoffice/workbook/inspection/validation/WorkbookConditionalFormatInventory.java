package com.onlyoffice.workbook.inspection.validation;

import com.onlyoffice.workbook.comparison.WorkbookComparison;
import com.onlyoffice.workbook.inspection.WorkbookExternalSources;
import com.onlyoffice.workbook.xml.WorkbookRuleXml;

import org.apache.poi.ss.usermodel.SheetVisibility;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 单工作簿条件格式清单，保持各表规则应用次序。@author WangYunL */
public final class WorkbookConditionalFormatInventory {
    private static final int MAX_RULES = 2000;
    private static final int MAX_RANGE_TEXT = 512;
    private static final int MAX_SETTINGS_TEXT = 1800;
    private static final int MAX_EXTERNAL_ENTRIES = 12;
    private static final int MAX_EXTERNAL_TEXT = 180;

    private WorkbookConditionalFormatInventory() {
    }

    public static Report inspect(XSSFWorkbook book, String revision) {
        return inspect(book, revision, -1, null);
    }

    /** 保留规则在原表中的次序，只筛选实际覆盖的规则。@author WangYunL */
    public static Report atCell(XSSFWorkbook book, String revision, String sheet, String address) {
        return inspect(book, revision, WorkbookRuleXml.requireSheet(book, sheet), WorkbookRuleXml.requireCell(address));
    }

    private static Report inspect(XSSFWorkbook book, String revision, int selectedSheet, CellReference cell) {
        WorkbookComparison.checkWorkbook(book);
        WorkbookExternalSources sources = WorkbookExternalSources.read(book);
        Report report = new Report(revision, cell == null ? "" : cell.formatAsString());
        int first = selectedSheet < 0 ? 0 : selectedSheet;
        int end = selectedSheet < 0 ? book.getNumberOfSheets() : selectedSheet + 1;
        for (int index = 0; index < book.getNumberOfSheets(); index++) {
            report.sheets.add(book.getSheetName(index));
        }
        for (int index = first; index < end; index++) {
            XSSFSheet sheet = book.getSheetAt(index);
            SheetVisibility visibility = book.getSheetVisibility(index);
            Entry firstStop = null;
            for (WorkbookConditionalFormatReader.Rule rule : WorkbookConditionalFormatReader.read(sheet)) {
                if (!WorkbookRuleXml.covers(rule.scope, cell)) {
                    continue;
                }
                if (report.entries.size() == MAX_RULES) {
                    report.truncated = true;
                    return report;
                }
                Entry entry = new Entry(sheet.getSheetName(), visibility, rule, report.address, sources, firstStop);
                report.entries.add(entry);
                if (cell != null && firstStop == null && entry.canStop()) {
                    firstStop = entry;
                }
            }
        }
        return report;
    }

    /** 规则顺序和原始优先级分别交付，范围首格供已授权只读视图定位。@author WangYunL */
    static final class Entry {
        public final String sheet;
        public final String visibility;
        public final String range;
        public final String anchor;
        public final String type;
        public final String settings;
        public final List<String> referenceIssues;
        public final List<String> externalDependencies;
        public final boolean locatable;
        public final int position;
        public final Integer priority;
        public final boolean stopIfTrue;
        public final Integer precedingStopPosition;

        Entry(String sheet, SheetVisibility visibility, WorkbookConditionalFormatReader.Rule rule, String address,
              WorkbookExternalSources sources, Entry firstStop) {
            this.sheet = sheet;
            this.visibility = visibility.name();
            range = WorkbookValidationInventory.excerpt(rule.address, MAX_RANGE_TEXT);
            anchor = address.isEmpty() ? WorkbookRuleXml.navigationCell(rule.address) : address;
            type = WorkbookValidationInventory.excerpt(WorkbookConditionalFormatReader.typeLabel(rule.type), MAX_RANGE_TEXT);
            settings = WorkbookValidationInventory.excerpt(String.join("\n", rule.settings), MAX_SETTINGS_TEXT);
            referenceIssues = rule.dependencies.broken;
            externalDependencies = external(rule.dependencies.external, sources);
            locatable = visibility == SheetVisibility.VISIBLE;
            position = rule.position;
            priority = Integer.compare(rule.priority, Integer.MAX_VALUE) == 0 ? null : rule.priority;
            stopIfTrue = rule.stopIfTrue;
            precedingStopPosition = precedingStop(firstStop, priority);
        }

        boolean canStop() {
            return stopIfTrue && priority != null;
        }

        /** 同优先级或缺失优先级时，无法确认谁先执行。@author WangYunL */
        private static Integer precedingStop(Entry firstStop, Integer priority) {
            if (firstStop == null || priority == null) {
                return null;
            }
            return firstStop.priority.compareTo(priority) < 0 ? firstStop.position : null;
        }
    }

    /** 直接依赖仅用文件内的关系元数据解释，不打开外部目标。@author WangYunL */
    private static List<String> external(Map<String, Set<Integer>> dependencies, WorkbookExternalSources sources) {
        List<String> labels = new ArrayList<>();
        for (Map.Entry<String, Set<Integer>> origin : dependencies.entrySet()) {
            for (int slot : origin.getValue()) {
                if (labels.size() == MAX_EXTERNAL_ENTRIES) {
                    labels.add("其余外部引用已省略");
                    return labels;
                }
                WorkbookExternalSources.Source source = sources.lookup(slot);
                String target = source == null ? "工作簿链接关系缺失" : source.sourceLabel();
                labels.add(origin.getKey() + " [" + slot + "] " + WorkbookValidationInventory.excerpt(target, MAX_EXTERNAL_TEXT));
            }
        }
        return labels;
    }

    /** 返回只读清单及用于定位同一快照的版本。@author WangYunL */
    public static final class Report {
        public final String revision;
        public final String address;
        public final List<String> sheets = new ArrayList<>();
        public final List<Entry> entries = new ArrayList<>();
        public boolean truncated;

        Report(String revision, String address) {
            this.revision = revision;
            this.address = address;
        }
    }
}
