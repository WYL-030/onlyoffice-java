package com.onlyoffice.workbook.comparison;

import com.onlyoffice.workbook.xml.WorkbookRuleXml;

import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;
import java.util.TreeMap;

import static com.onlyoffice.workbook.xml.WorkbookRuleXml.child;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.children;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.text;

/** 按范围名称核对标准允许编辑区域和 ONLYOFFICE 用户保护区域。@author WangYunL */
final class WorkbookProtectedRanges {
    private static final String PROTECTED_RANGES = "protectedRanges";
    private static final String PROTECTED_RANGE = "protectedRange";
    private static final String SECURITY_DESCRIPTOR = "securityDescriptor";
    private static final String NATIVE_EXTENSION = "{231B7EB2-2AFC-4442-B178-5FFDF5851E7C}";
    private static final String EXTENSIONS = "extLst";
    private static final String EXTENSION = "ext";
    private static final String NATIVE_RANGES = "userProtectedRanges";
    private static final String NATIVE_RANGE = "userProtectedRange";
    private static final String STANDARD_LABEL = "允许编辑区域";
    private static final String NATIVE_LABEL = "用户保护区域";
    private static final String NAME = "name";
    private static final String TYPE = "type";
    private static final String SQREF = "sqref";

    private WorkbookProtectedRanges() {
    }

    static void compare(WorkbookComparisonResult result, WorkbookComparisonResult.SheetPair pair,
                        XSSFSheet before, XSSFSheet after) {
        Map<String, Rule> original = read(before);
        Map<String, Rule> revised = read(after);
        Set<String> keys = new LinkedHashSet<>(original.keySet());
        keys.addAll(revised.keySet());
        for (String key : keys) {
            append(result, pair, original.get(key), revised.get(key));
        }
    }

    private static Map<String, Rule> read(XSSFSheet sheet) {
        if (sheet == null) {
            return Collections.emptyMap();
        }
        Node root = sheet.getCTWorksheet().getDomNode();
        Map<String, Rule> rules = new LinkedHashMap<>();
        readStandard(child(root, PROTECTED_RANGES), rules);
        for (Element ext : children(child(root, EXTENSIONS), EXTENSION)) {
            // 扩展规范中的现代定义覆盖同名的兼容副本。@author WangYunL
            readStandard(child(ext, WorkbookRuleXml.X14, PROTECTED_RANGES), rules);
            if (NATIVE_EXTENSION.equalsIgnoreCase(ext.getAttribute("uri"))) {
                for (Element item : children(child(ext, NATIVE_RANGES), NATIVE_RANGE)) {
                    add(rules, NATIVE_LABEL, item, item.getAttribute(SQREF), nativeDetails(item));
                }
            }
        }
        return rules;
    }

    private static void readStandard(Element group, Map<String, Rule> rules) {
        for (Element item : children(group, PROTECTED_RANGE)) {
            String range = WorkbookRuleXml.attribute(item, SQREF, text(child(item, WorkbookRuleXml.XM, SQREF)));
            Set<String> descriptors = new LinkedHashSet<>();
            addDescriptor(descriptors, item.getAttribute(SECURITY_DESCRIPTOR));
            children(item, SECURITY_DESCRIPTOR).forEach(value -> addDescriptor(descriptors, text(value)));
            boolean password = WorkbookProtectionSettings.passwordSet(item, "password", "hashValue");
            Details details = new Details(password ? "设有密码" : "未设密码", descriptors);
            add(rules, STANDARD_LABEL, item, range, details);
        }
    }

    private static void addDescriptor(Set<String> descriptors, String value) {
        if (!value.trim().isEmpty()) {
            descriptors.add(value.trim());
        }
    }

    private static Details nativeDetails(Element item) {
        StringJoiner lines = new StringJoiner("\n");
        String mode = item.getAttribute(TYPE);
        if (!mode.isEmpty()) {
            lines.add("默认权限 · " + permission(mode));
        }
        String note = text(child(item, "text")).trim();
        if (!note.isEmpty()) {
            lines.add("提示 · " + note);
        }
        Map<String, String> principals = new TreeMap<>();
        people(principals, child(item, "users"), "user", "人员");
        people(principals, child(item, "usersGroups"), "usersGroup", "用户组");
        principals.values().forEach(lines::add);
        return new Details(lines.toString(), principals.keySet());
    }

    private static void people(Map<String, String> principals, Element group, String local, String label) {
        for (Element person : children(group, local)) {
            String name = WorkbookRuleXml.attribute(person, NAME, "未命名");
            String id = WorkbookRuleXml.attribute(person, "id", name);
            String type = permission(person.getAttribute(TYPE));
            String shown = label + " · " + name + " · " + type;
            // 账户标识只参与对照，页面显示保存的名称与权限。@author WangYunL
            principals.put(label + "\0" + id + "\0" + shown, shown);
        }
    }

    private static String permission(String type) {
        switch (type.toLowerCase(Locale.ROOT)) {
            case "edit": return "可编辑";
            case "view": return "仅查看";
            case "notview": return "禁止查看";
            case "": return "使用默认权限";
            default: return type;
        }
    }

    private static void add(Map<String, Rule> rules, String kind, Element node, String scope, Details details) {
        String name = node.getAttribute(NAME).trim();
        List<String> ranges = WorkbookRuleXml.ranges(scope);
        Collections.sort(ranges);
        if (!name.isEmpty() && !ranges.isEmpty()) {
            String key = kind + "\0" + name.toLowerCase(Locale.ROOT);
            rules.put(key, new Rule(kind, name, String.join(" ", ranges), details));
        }
    }

    private static void append(WorkbookComparisonResult result, WorkbookComparisonResult.SheetPair pair, Rule before, Rule after) {
        Rule known = before == null ? after : before;
        List<String> fields = new ArrayList<>();
        if (before == null) {
            fields.add("新增");
        } else if (after == null) {
            fields.add("删除");
        } else {
            if (!before.label.equals(after.label)) {
                fields.add("名称");
            }
            if (!before.scope.equals(after.scope)) {
                fields.add("范围");
            }
            if (!before.details.shown.equals(after.details.shown) || !before.details.principals.equals(after.details.principals)) {
                fields.add("授权设置");
            }
        }
        if (fields.isEmpty()) {
            return;
        }
        WorkbookComparisonResult.RangeLocation location = new WorkbookComparisonResult.RangeLocation(
            before == null ? null : before.scope, after == null ? null : after.scope);
        result.addRange(pair, WorkbookProtectionSettings.KIND, known.label, known.kind + " · " + String.join("、", fields),
            before == null ? null : before.cell(), after == null ? null : after.cell(), location);
    }

    /** 仅返回可读说明，原始账户标识和安全描述符保留在比较过程内。@author WangYunL */
    private static final class Details {
        final String shown;
        final Set<String> principals;

        Details(String shown, Set<String> principals) {
            this.shown = shown;
            this.principals = principals;
        }
    }

    /** 授权规则的实际范围与说明分别供定位和清单展示。@author WangYunL */
    private static final class Rule {
        final String kind;
        final String label;
        final String scope;
        final Details details;

        Rule(String kind, String label, String scope, Details details) {
            this.kind = kind;
            this.label = label;
            this.scope = scope;
            this.details = details;
        }

        WorkbookComparisonCell cell() {
            StringJoiner value = new StringJoiner("\n").add("名称 · " + label).add("范围 · " + scope);
            if (!details.shown.isEmpty()) {
                value.add(details.shown);
            }
            if (STANDARD_LABEL.equals(kind) && !details.principals.isEmpty()) {
                value.add("授权描述 · " + details.principals.size() + " 项");
            }
            return WorkbookComparisonCell.structure(value.toString());
        }
    }
}
