package com.onlyoffice.workbook.comparison;

import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.w3c.dom.Element;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static com.onlyoffice.workbook.xml.WorkbookRuleXml.child;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.setting;

/** 对照工作簿结构与工作表的保护设置，密码只判断是否保存了校验信息。@author WangYunL */
public final class WorkbookProtectionSettings {
    public static final String KIND = "protection";
    private static final String WORKBOOK_NODE = "workbookProtection";
    private static final String SHEET_NODE = "sheetProtection";
    private static final String[] WORKBOOK_LOCKS = {"lockStructure", "lockWindows", "lockRevision"};
    private static final String[] WORKBOOK_LABELS = {"锁定工作簿结构", "锁定工作簿窗口", "锁定工作簿修订"};
    private static final String[] PASSWORDS = {"workbookPassword", "workbookPassword", "revisionsPassword"};
    private static final String[] HASHES = {"workbookHashValue", "workbookHashValue", "revisionsHashValue"};
    private static final Action[] ACTIONS = {
        new Action("selectLockedCells", "选择锁定单元格", false),
        new Action("selectUnlockedCells", "选择未锁定单元格", false),
        new Action("formatCells", "设置单元格格式", true),
        new Action("formatColumns", "设置列格式", true),
        new Action("formatRows", "设置行格式", true),
        new Action("insertColumns", "插入列", true),
        new Action("insertRows", "插入行", true),
        new Action("insertHyperlinks", "插入超链接", true),
        new Action("deleteColumns", "删除列", true),
        new Action("deleteRows", "删除行", true),
        new Action("sort", "排序", true),
        new Action("autoFilter", "使用自动筛选", true),
        new Action("pivotTables", "使用数据透视表", true),
        new Action("objects", "编辑对象", false),
        new Action("scenarios", "编辑方案", false)
    };

    private WorkbookProtectionSettings() {
    }

    static void compareWorkbook(WorkbookComparisonResult result, XSSFWorkbook before, XSSFWorkbook after) {
        Element original = child(before.getCTWorkbook().getDomNode(), WORKBOOK_NODE);
        Element revised = child(after.getCTWorkbook().getDomNode(), WORKBOOK_NODE);
        WorkbookComparisonResult.SheetPair scope = null;
        for (int index = 0; index < WORKBOOK_LOCKS.length; index++) {
            String left = workbookState(original, index);
            String right = workbookState(revised, index);
            if (!left.equals(right)) {
                if (scope == null) {
                    scope = result.sheets.stream().filter(pair -> pair.workbookScope).findFirst().orElseGet(result::workbookGroup);
                }
                add(result, scope, WORKBOOK_LABELS[index], left, right);
            }
        }
    }

    private static String workbookState(Element element, int index) {
        if (!setting(element, WORKBOOK_LOCKS[index], false)) {
            return "未锁定";
        }
        return passwordSet(element, PASSWORDS[index], HASHES[index]) ? "已锁定 · 设有密码" : "已锁定 · 未设密码";
    }

    static void compareSheet(WorkbookComparisonResult result, WorkbookComparisonResult.SheetPair pair,
                             XSSFSheet before, XSSFSheet after) {
        Element original = sheetProtection(before);
        Element revised = sheetProtection(after);
        boolean wasProtected = setting(original, "sheet", false);
        boolean isProtected = setting(revised, "sheet", false);
        if (wasProtected != isProtected) {
            add(result, pair, "工作表保护", sheetState(original, wasProtected, before), sheetState(revised, isProtected, after));
        } else if (isProtected) {
            add(result, pair, "工作表保护密码状态", passwordState(original), passwordState(revised));
            for (Action action : ACTIONS) {
                add(result, pair, action.label, action.allowed(original), action.allowed(revised));
            }
        }
    }

    private static Element sheetProtection(XSSFSheet sheet) {
        return sheet == null ? null : child(sheet.getCTWorksheet().getDomNode(), SHEET_NODE);
    }

    private static String sheetState(Element protectedSheet, boolean active, XSSFSheet sheet) {
        if (sheet == null) {
            return null;
        }
        if (!active) {
            return "未启用";
        }
        List<String> allowed = new ArrayList<>();
        for (Action action : ACTIONS) {
            if (!action.blocked(protectedSheet)) {
                allowed.add(action.label);
            }
        }
        String actions = allowed.isEmpty() ? "无" : String.join("、", allowed);
        return "已启用 · " + passwordState(protectedSheet) + "\n允许操作 · " + actions;
    }

    private static String passwordState(Element element) {
        return passwordSet(element, "password", "hashValue") ? "设有密码" : "未设密码";
    }

    /** 兼容传统校验值与现代哈希，只保留密码是否已设置。@author WangYunL */
    static boolean passwordSet(Element element, String legacy, String hash) {
        return element != null && (!element.getAttribute(legacy).isEmpty() || !element.getAttribute(hash).isEmpty());
    }

    private static void add(WorkbookComparisonResult result, WorkbookComparisonResult.SheetPair pair,
                            String label, String before, String after) {
        if (!Objects.equals(before, after)) {
            result.add(pair, KIND, null, label, WorkbookComparisonCell.structure(before), WorkbookComparisonCell.structure(after));
        }
    }

    /** OOXML 标记为受限，页面展示对应操作是否允许。@author WangYunL */
    private static final class Action {
        final String attribute;
        final String label;
        final boolean defaultBlocked;

        Action(String attribute, String label, boolean defaultBlocked) {
            this.attribute = attribute;
            this.label = label;
            this.defaultBlocked = defaultBlocked;
        }

        boolean blocked(Element element) {
            return setting(element, attribute, defaultBlocked);
        }

        String allowed(Element element) {
            return blocked(element) ? "受限" : "允许";
        }
    }
}
