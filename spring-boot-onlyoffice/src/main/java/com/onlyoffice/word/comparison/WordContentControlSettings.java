package com.onlyoffice.word.comparison;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.onlyoffice.word.xml.WordMarkPart;

import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.StringJoiner;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 提取保存的 Word 内容控件属性，内部编号和已呈现的正文另由原有流程处理。@author WangYunL */
public final class WordContentControlSettings {
    private static final String WORD_2010 = "http://schemas.microsoft.com/office/word/2010/wordml";
    private static final String WORD_2012 = "http://schemas.microsoft.com/office/word/2012/wordml";
    private static final String VALUE = "val";
    private static final String ID = "storeItemID";
    private static final String TYPE = "控件类型";
    private static final String TAG = "tag";
    private static final String ALIAS = "alias";
    private static final String PLACEHOLDER = "placeholder";
    private static final String OPTIONS = "listItem";
    private static final String SELECTED = "lastValue";
    private static final String DATA = "dataBinding";
    private static final String SHOWING_PLACEHOLDER = "showingPlcHdr";
    private static final String TEMPORARY = "temporary";
    private static final String BOUNDING_BOX = "boundingBox";
    private static final String MULTILINE = "multiLine";
    private static final String LOCK_REPEAT = "doNotAllowInsertDeleteSection";
    private static final String UNIQUE_PART = "docPartUnique";
    private static final int MAX_SUMMARY = 1800;
    private static final int CAPACITY = 24;
    private static final Pattern STORE_ID = Pattern.compile("[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}");
    private static final Pattern PREFIX = Pattern.compile("\\G\\s*xmlns(?::([\\w.-]+))?\\s*=\\s*(['\"])(.*?)\\2");
    private static final Map<String, String> TYPES = types();
    final String kind;
    /** 内容控件的标签，仅供内部处理，不写入 JSON。@author WangYunL 2026-12-23 */
    @JsonIgnore
    public final String tag;
    @JsonIgnore
    public final String title;
    @JsonIgnore
    public final Map<String, String> values;

    WordContentControlSettings(Element properties, String level) {
        Element type = readType(properties);
        kind = type == null ? "richText" : type.getLocalName();
        tag = stored(properties, TAG);
        title = stored(properties, ALIAS);
        Map<String, String> settings = new LinkedHashMap<>(CAPACITY);
        settings.put(TYPE, TYPES.get(kind));
        settings.put("放置范围", level);
        copy(settings, "标题", title);
        copy(settings, "标记", tag);
        settings.put("锁定", lock(stored(properties, "lock")));
        Element placeholder = child(properties, PLACEHOLDER);
        copy(settings, "占位文档部件", stored(placeholder, "docPart"));
        if (on(child(properties, SHOWING_PLACEHOLDER))) {
            settings.put("显示占位内容", "是");
        }
        if (on(child(properties, TEMPORARY))) {
            settings.put("编辑后移除控件", "是");
        }
        String mode = attribute(child(properties, "appearance"), VALUE);
        if (!mode.isEmpty() && !BOUNDING_BOX.equals(mode)) {
            settings.put("显示方式", appearance(mode));
        }
        copy(settings, "控件颜色", stored(properties, "color"));
        binding(settings, properties);
        specific(settings, type);
        values = Collections.unmodifiableMap(settings);
    }

    private static Map<String, String> types() {
        Map<String, String> names = new LinkedHashMap<>(CAPACITY);
        names.put("richText", "富文本");
        names.put("rich", "富文本");
        names.put("text", "纯文本");
        names.put("picture", "图片");
        names.put("comboBox", "组合框");
        names.put("dropDownList", "下拉列表");
        names.put("date", "日期");
        names.put("checkbox", "复选框");
        names.put("group", "组");
        names.put("equation", "公式");
        names.put("citation", "引文");
        names.put("bibliography", "书目");
        names.put("docPartObj", "文档部件");
        names.put("docPartList", "文档部件库");
        names.put("repeatingSection", "重复节");
        names.put("repeatingSectionItem", "重复项");
        return names;
    }

    private static Element readType(Element root) {
        for (Node node = root == null ? null : root.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (supported(node) && TYPES.containsKey(node.getLocalName())) {
                return (Element) node;
            }
        }
        return null;
    }

    private void specific(Map<String, String> values, Element type) {
        switch (kind) {
            case "dropDownList":
            case "comboBox":
                choices(values, type);
                break;
            case "date":
                copy(values, "日期格式", stored(type, "dateFormat"));
                copy(values, "日期语言", stored(type, "lid"));
                copy(values, "日历类型", stored(type, "calendar"));
                copy(values, "保存日期方式", stored(type, "storeMappedDataAs"));
                copy(values, "保存日期值", attribute(type, "fullDate"));
                break;
            case "checkbox":
                values.put("勾选状态", on(child(type, "checked")) ? "已勾选" : "未勾选");
                symbol(values, child(type, "checkedState"), "选中符号");
                symbol(values, child(type, "uncheckedState"), "未选中符号");
                break;
            case "text":
                if (enabled(attribute(type, MULTILINE))) {
                    values.put("允许多行", "是");
                }
                break;
            case "repeatingSection":
                copy(values, "重复项标题", stored(type, "sectionTitle"));
                if (on(child(type, LOCK_REPEAT))) {
                    values.put("插入或删除重复项", "受限");
                }
                break;
            case "docPartObj":
            case "docPartList":
                copy(values, "部件库", stored(type, "docPartGallery"));
                copy(values, "部件类别", stored(type, "docPartCategory"));
                if (on(child(type, UNIQUE_PART))) {
                    values.put("唯一部件", "是");
                }
                break;
            default:
                break;
        }
    }

    private static void choices(Map<String, String> values, Element parent) {
        int sequence = 0;
        for (Node child = parent.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (supported(child) && OPTIONS.equals(child.getLocalName())) {
                Element choice = (Element) child;
                String label = "选项 " + ++sequence;
                String value = attribute(choice, "value");
                String display = attribute(choice, "displayText");
                values.put(label + " 显示名", display.isEmpty() ? value : display);
                values.put(label + " 保存值", value);
            }
        }
        values.put("选项数量", Integer.toString(sequence));
        copy(values, "最后选择值", attribute(parent, SELECTED));
    }

    private static void binding(Map<String, String> values, Element properties) {
        Element normal = child(properties, DATA, false);
        Element extended = child(properties, DATA, true);
        binding(values, normal, "绑定");
        binding(values, extended, "扩展绑定");
    }

    private static void binding(Map<String, String> values, Element binding, String label) {
        if (binding == null) {
            return;
        }
        values.put(label + "来源", normalizedId(attribute(binding, ID)));
        values.put(label + " XPath", attribute(binding, "xpath").trim());
        copy(values, label + "命名空间", normalizedPrefixes(attribute(binding, "prefixMappings")));
    }

    private static String normalizedId(String raw) {
        String value = raw.trim();
        String id = value.startsWith("{") && value.endsWith("}") ? value.substring(1, value.length() - 1) : value;
        return STORE_ID.matcher(id).matches() ? id.toLowerCase(Locale.ROOT) : value;
    }

    private static String normalizedPrefixes(String raw) {
        String value = raw.trim();
        Matcher matcher = PREFIX.matcher(value);
        Map<String, String> declarations = new TreeMap<>();
        int end = 0;
        while (matcher.find()) {
            String key = matcher.group(1) == null ? "" : matcher.group(1);
            if (declarations.putIfAbsent(key, matcher.group(3)) != null) {
                return value;
            }
            end = matcher.end();
        }
        if (end != value.length()) {
            return value;
        }
        StringJoiner normalized = new StringJoiner(" ");
        declarations.forEach((key, uri) -> normalized.add((key.isEmpty() ? "xmlns" : "xmlns:" + key) + "=\"" + uri + "\""));
        return normalized.toString();
    }

    private static void symbol(Map<String, String> values, Element symbol, String label) {
        copy(values, label, attribute(symbol, VALUE));
        copy(values, label + "字体", attribute(symbol, "font"));
    }

    private static void copy(Map<String, String> values, String key, String value) {
        if (!value.isEmpty()) {
            values.put(key, value);
        }
    }

    private static String lock(String setting) {
        switch (setting) {
            case "sdtLocked": return "锁定控件";
            case "contentLocked": return "锁定内容";
            case "sdtContentLocked": return "锁定控件及内容";
            case "":
            case "unlocked": return "未锁定";
            default: return setting;
        }
    }

    private static String appearance(String mode) {
        switch (mode) {
            case "tags": return "起止标记";
            case "hidden": return "隐藏边界";
            default: return mode;
        }
    }

    private static boolean on(Element node) {
        if (node == null) {
            return false;
        }
        String value = attribute(node, VALUE);
        return value.isEmpty() || enabled(value);
    }

    private static boolean enabled(String value) {
        return "1".equals(value) || "on".equalsIgnoreCase(value) || Boolean.parseBoolean(value);
    }

    private static String stored(Element root, String name) {
        return attribute(child(root, name), VALUE);
    }

    private static String attribute(Element element, String name) {
        if (element == null) {
            return "";
        }
        String prefix = element.getAttributeNS(element.getNamespaceURI(), name);
        if (!prefix.isEmpty()) {
            return prefix;
        }
        String standard = element.getAttributeNS(WordMarkPart.WORD, name);
        return standard.isEmpty() ? element.getAttributeNS(WordMarkPart.STRICT_WORD, name) : standard;
    }

    private static Element child(Element root, String name) {
        Element normal = child(root, name, false);
        return normal != null ? normal : child(root, name, true);
    }

    private static Element child(Element root, String name, boolean extended) {
        for (Node node = root == null ? null : root.getFirstChild(); node != null; node = node.getNextSibling()) {
            boolean namespace = extended ? extension(node) : !WordMarkPart.wordName(node).isEmpty();
            if (namespace && name.equals(node.getLocalName())) {
                return (Element) node;
            }
        }
        return null;
    }

    private static boolean supported(Node node) {
        return !WordMarkPart.wordName(node).isEmpty() || extension(node);
    }

    private static boolean extension(Node node) {
        String uri = node.getNamespaceURI();
        return WORD_2010.equals(uri) || WORD_2012.equals(uri);
    }

    static String describe(WordContentControlSettings source, WordContentControlSettings other) {
        if (source == null) {
            return "";
        }
        if (other == null) {
            return summary(source.values, source.values.keySet());
        }
        Set<String> all = new LinkedHashSet<>(source.values.keySet());
        all.addAll(other.values.keySet());
        all.removeIf(key -> Objects.equals(source.values.get(key), other.values.get(key)));
        return summary(source.values, all);
    }

    private static String summary(Map<String, String> values, Set<String> keys) {
        StringJoiner result = new StringJoiner("\n");
        for (String key : keys) {
            String value = values.getOrDefault(key, "未设置");
            result.add(key + " · " + (value.isEmpty() ? "空值" : value));
        }
        return excerpt(result.toString(), MAX_SUMMARY);
    }

    static String excerpt(String value, int length) {
        if (value.length() <= length) {
            return value;
        }
        int end = Character.isHighSurrogate(value.charAt(length - 1)) ? length - 1 : length;
        return value.substring(0, end) + "…";
    }
}
