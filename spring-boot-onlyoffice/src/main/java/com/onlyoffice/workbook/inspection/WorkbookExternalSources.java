package com.onlyoffice.workbook.inspection;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.onlyoffice.workbook.xml.WorkbookRuleXml;
import com.onlyoffice.workbook.xml.WorkbookXmlParts;

import org.apache.poi.ooxml.POIXMLDocumentPart;
import org.apache.poi.openxml4j.opc.PackageRelationship;
import org.apache.poi.openxml4j.opc.TargetMode;
import org.apache.poi.xssf.model.ExternalLinksTable;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.StringJoiner;

/** 按工作簿声明的顺序解析外链编号和包关系，仅比较本地保存的来源元数据。@author WangYunL */
public final class WorkbookExternalSources {
    private static final String EXTERNAL_TARGET = "/externalLinkPath";
    private static final String MISSING_RELATION = "工作簿链接关系缺失";
    private static final String OTHER_OBJECT = "非工作簿外部对象";
    private static final String WORKBOOK = "外部工作簿";
    private static final String REFERS_TO = "refersTo";
    private static final String EXTERNAL_REFERENCE = "externalReference";
    private static final String SHEET_NAMES = "sheetNames";
    private static final String SHEET_NAME = "sheetName";
    private static final String DEFINED_NAMES = "definedNames";
    private static final String DEFINED_NAME = "definedName";
    private static final int PREVIEW_LENGTH = 1800;
    /** 工作簿的外部来源记录，仅供内部处理，不写入 JSON。@author WangYunL 2026-12-23 */
    @JsonIgnore
    public final List<Source> entries;
    @JsonIgnore
    public final String updatePolicy;

    private WorkbookExternalSources(List<Source> entries, String updatePolicy) {
        this.entries = entries;
        this.updatePolicy = updatePolicy;
    }

    public static WorkbookExternalSources read(XSSFWorkbook workbook) {
        Node root = workbook.getCTWorkbook().getDomNode();
        Element references = WorkbookRuleXml.child(root, "externalReferences");
        List<Source> result = new ArrayList<>();
        for (Element reference : WorkbookRuleXml.children(references, EXTERNAL_REFERENCE)) {
            POIXMLDocumentPart part = workbook.getRelationById(WorkbookXmlParts.relationshipId(reference));
            result.add(readSource(result.size() + 1, part));
        }
        Element properties = WorkbookRuleXml.child(root, "workbookPr");
        String policy = properties == null ? "userSet" : WorkbookRuleXml.attribute(properties, "updateLinks", "userSet");
        return new WorkbookExternalSources(result, policy);
    }

    public String policyLabel() {
        switch (updatePolicy) {
            case "always": return "打开时自动更新";
            case "never": return "打开时不更新";
            case "userSet": return "遵循用户设置";
            default: return updatePolicy;
        }
    }

    public Source lookup(int slot) {
        return slot >= 1 && slot <= entries.size() ? entries.get(slot - 1) : null;
    }

    private static Source readSource(int slot, POIXMLDocumentPart part) {
        if (!(part instanceof ExternalLinksTable)) {
            return new Source(slot, MISSING_RELATION, "", Collections.emptyList(), Collections.emptyList());
        }
        ExternalLinksTable table = (ExternalLinksTable) part;
        Node xml = table.getCTExternalLink().getDomNode();
        Element externalBook = WorkbookRuleXml.child(xml, "externalBook");
        if (externalBook == null) {
            return new Source(slot, OTHER_OBJECT, "", Collections.emptyList(), Collections.emptyList());
        }
        String id = WorkbookXmlParts.relationshipId(externalBook);
        PackageRelationship link = table.getPackagePart().getRelationship(id);
        String target = link != null && link.getTargetMode() == TargetMode.EXTERNAL
            && link.getRelationshipType().endsWith(EXTERNAL_TARGET) ? link.getTargetURI().toString() : "";
        List<String> sheets = new ArrayList<>();
        for (Element sheet : WorkbookRuleXml.children(WorkbookRuleXml.child(externalBook, SHEET_NAMES), SHEET_NAME)) {
            sheets.add(sheet.getAttribute("val"));
        }
        List<String> names = new ArrayList<>();
        for (Element name : WorkbookRuleXml.children(WorkbookRuleXml.child(externalBook, DEFINED_NAMES), DEFINED_NAME)) {
            String scope = sheetScope(name.getAttribute("sheetId"), sheets);
            names.add(scope + "\0" + name.getAttribute("name") + "\0" + name.getAttribute(REFERS_TO));
        }
        Collections.sort(names);
        return new Source(slot, target.isEmpty() ? MISSING_RELATION : WORKBOOK, target, sheets, names);
    }

    private static String sheetScope(String value, List<String> sheets) {
        if (value.isEmpty()) {
            return "";
        }
        try {
            int index = Integer.parseInt(value);
            if (index >= 0 && index < sheets.size()) {
                return sheets.get(index);
            }
        } catch (NumberFormatException ignored) {
            // 保留异常范围的保存值，避免把无效声明合并到整本书范围。@author WangYunL
        }
        return "工作表编号 " + value;
    }

    /** 链接目标只作为文件中的文字返回，缓存中的外部单元格数据不进入清单。@author WangYunL */
    public static final class Source {
        @JsonIgnore
        public final int slot;
        @JsonIgnore
        public final String type;
        @JsonIgnore
        public final String target;
        final List<String> sheets;
        final List<String> names;

        Source(int slot, String type, String target, List<String> sheets, List<String> names) {
            this.slot = slot;
            this.type = type;
            this.target = target;
            this.sheets = sheets;
            this.names = names;
        }

        public List<Object> definition() {
            return Arrays.asList(type, target, sheets, names);
        }

        public String sourceLabel() {
            return target.isEmpty() ? type : target;
        }

        public String describe(int references) {
            StringJoiner content = new StringJoiner("\n")
                .add("来源 · " + excerpt(sourceLabel())).add("引用编号 · [" + slot + "]")
                .add("直接引用公式 · " + references + " 个");
            if (!sheets.isEmpty()) {
                content.add("源工作表 · " + excerpt(String.join("、", sheets)));
            }
            if (!names.isEmpty()) {
                StringJoiner descriptions = new StringJoiner("；");
                for (String name : names) {
                    String[] parts = name.split("\0", -1);
                    descriptions.add((parts[0].isEmpty() ? "" : parts[0] + "!") + parts[1] + " → " + parts[2]);
                }
                content.add("外部名称 · " + excerpt(descriptions.toString()));
            }
            return content.toString();
        }
    }

    public static String excerpt(String value) {
        if (value.length() <= PREVIEW_LENGTH) {
            return value;
        }
        int end = Character.isHighSurrogate(value.charAt(PREVIEW_LENGTH - 1)) ? PREVIEW_LENGTH - 1 : PREVIEW_LENGTH;
        return value.substring(0, end) + "…";
    }
}
