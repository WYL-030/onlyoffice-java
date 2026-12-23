package com.onlyoffice.document.metadata;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** 对照两份冻结 Word 文件中的文档信息，忽略自定义属性编号和在包中的顺序。@author WangYunL */
public final class WordPropertyComparison {
    private static final String CUSTOM = "http://schemas.openxmlformats.org/officeDocument/2006/custom-properties";
    private static final String CUSTOM_STRICT = "http://purl.oclc.org/ooxml/officeDocument/customProperties";
    private static final String VALUE = "http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes";
    private static final String VALUE_STRICT = "http://purl.oclc.org/ooxml/officeDocument/docPropsVTypes";
    private static final String PROPERTIES_ROOT = "Properties";
    private static final String ANY_XML_NAME = "*";
    private static final String CUSTOM_GROUP = "自定义";
    private static final String TEXT_TYPE = "文本";
    private static final String NUMBER_TYPE = "数字";
    private static final String DATE_TYPE = "日期";
    private static final String BOOLEAN_TYPE = "布尔";
    private static final String ADDED = "added";
    private static final String REMOVED = "removed";
    private static final int MAX_PROPERTIES = 500;
    /** 每侧有独立的属性数上限，合并后的最大全清单长度。@author WangYunL */
    public static final int MAX_COMPARED_PROPERTIES = MAX_PROPERTIES + MAX_PROPERTIES;
    private static final int MAX_DISPLAY = 1024;
    private static final int MAX_QUERY = 200;
    private static final Set<String> TEXT = new HashSet<>(Arrays.asList("lpwstr", "lpstr", "bstr"));
    private static final Set<String> NUMBER = new HashSet<>(Arrays.asList("i1", "i2", "i4", "i8", "int",
        "ui1", "ui2", "ui4", "ui8", "uint", "r4", "r8", "decimal", "cy"));

    private WordPropertyComparison() {}

    public static Result compare(Path original, Path revised) {
        return inspect(original, revised, null);
    }

    /** 只展开一行完整值，避免清单一次性返回全部长属性。@author WangYunL */
    public static Row detail(Path original, Path revised, int number) {
        return details(original, revised, Collections.singletonList(number)).get(0);
    }

    /** 一次读取当前筛选所需的完整属性，保持全清单原序。@author WangYunL */
    public static List<Row> details(Path original, Path revised, List<Integer> numbers) {
        Set<Integer> wanted = new HashSet<>(numbers);
        boolean invalid = wanted.stream().anyMatch(number -> number < 1 || number > MAX_COMPARED_PROPERTIES);
        if (wanted.isEmpty() || wanted.size() != numbers.size() || invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "属性序号超出范围或重复");
        }
        Result result = inspect(original, revised, wanted);
        if (result.rows.size() != wanted.size()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "当前比较没有这项属性");
        }
        return result.rows;
    }

    /** 搜索完整可对照项，只返回全清单序号，前端仍展示摘要。@author WangYunL */
    public static List<Integer> search(Path original, Path revised, String query) {
        String term = query.trim().toLowerCase(Locale.ROOT);
        if (term.isEmpty() || query.length() > MAX_QUERY) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请输入 1 至 200 个字符的属性搜索词");
        }
        Pair pair = readPair(original, revised);
        List<Integer> matches = new ArrayList<>();
        int number = 0;
        for (String key : pair.keys) {
            number++;
            if (matches(pair.left.values.get(key), term) || matches(pair.right.values.get(key), term)) {
                matches.add(number);
            }
        }
        return matches;
    }

    private static boolean matches(Property property, String term) {
        return property != null && (property.label.toLowerCase(Locale.ROOT).contains(term)
            || property.value.toLowerCase(Locale.ROOT).contains(term));
    }

    private static Result inspect(Path original, Path revised, Set<Integer> wanted) {
        Pair pair = readPair(original, revised);
        boolean full = wanted != null;
        List<Row> rows = new ArrayList<>(full ? wanted.size() : pair.keys.size());
        int number = 0;
        for (String key : pair.keys) {
            number++;
            if (!full || wanted.contains(number)) {
                rows.add(new Row(number, pair.left.values.get(key), pair.right.values.get(key), full));
            }
        }
        return new Result(rows, pair.left.unsupported.size(), pair.right.unsupported.size());
    }

    private static Pair readPair(Path original, Path revised) {
        try {
            return new Pair(read(original), read(revised));
        } catch (IOException failure) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "无法读取所选 Word 的文档属性", failure);
        }
    }

    /** 清单、展开与搜索沿用同一个排序及被排除项规则，序号不会因搜索变化。@author WangYunL */
    private static final class Pair {
        final Snapshot left;
        final Snapshot right;
        final Set<String> keys;

        private Pair(Snapshot left, Snapshot right) {
            this.left = left;
            this.right = right;
            keys = new TreeSet<>(left.values.keySet());
            keys.addAll(right.values.keySet());
            keys.removeAll(left.unsupported);
            keys.removeAll(right.unsupported);
        }
    }

    private static Snapshot read(Path path) throws IOException {
        try (OfficePropertiesPackage source = new OfficePropertiesPackage(path, true)) {
            OfficePropertiesPackage.Summary summary = source.summary("");
            if (summary.fields.size() + summary.customCount > MAX_PROPERTIES) {
                throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "每份 Word 最多可核对 500 项文档属性");
            }
            Snapshot result = new Snapshot();
            for (OfficePropertiesPackage.Entry entry : summary.fields) {
                result.add("0/" + entry.key, new Property(entry.label, "常规", "", entry.fullValue));
            }
            Element custom = source.customProperties();
            if (custom != null) {
                readCustom(custom, result);
            }
            return result;
        }
    }

    private static void readCustom(Element root, Snapshot result) throws IOException {
        String namespace = root.getNamespaceURI();
        boolean customNamespace = CUSTOM.equals(namespace) || CUSTOM_STRICT.equals(namespace);
        if (!customNamespace || !PROPERTIES_ROOT.equals(root.getLocalName())) {
            throw new IOException("Word 自定义属性部件无效");
        }
        for (Node node = root.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (!(node instanceof Element) || !"property".equals(node.getLocalName()) || !namespace.equals(node.getNamespaceURI())) {
                continue;
            }
            String name = ((Element) node).getAttribute("name");
            if (name.isEmpty()) {
                throw new IOException("自定义属性缺少名称");
            }
            result.add("1/" + name, customValue(name, (Element) node));
        }
    }

    private static Property customValue(String name, Element field) {
        Element value = null;
        for (Node node = field.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element) {
                if (value != null) {
                    return null;
                }
                value = (Element) node;
            }
        }
        if (value == null || value.getElementsByTagNameNS(ANY_XML_NAME, ANY_XML_NAME).getLength() > 0) {
            return null;
        }
        String namespace = value.getNamespaceURI();
        if (!VALUE.equals(namespace) && !VALUE_STRICT.equals(namespace)) {
            return null;
        }
        return scalarValue(name, value.getLocalName(), value.getTextContent());
    }

    private static Property scalarValue(String name, String type, String text) {
        if (TEXT.contains(type)) {
            return new Property(name, CUSTOM_GROUP, TEXT_TYPE, text);
        }
        if (NUMBER.contains(type)) {
            return new Property(name, CUSTOM_GROUP, NUMBER_TYPE, text.trim());
        }
        switch (type) {
            case "filetime":
            case "date":
                return new Property(name, CUSTOM_GROUP, DATE_TYPE, text.trim());
            case "bool":
                return booleanValue(name, text.trim());
            default:
                return null;
        }
    }

    private static Property booleanValue(String name, String value) {
        switch (value) {
            case "true":
            case "1":
                return new Property(name, CUSTOM_GROUP, BOOLEAN_TYPE, "是");
            case "false":
            case "0":
                return new Property(name, CUSTOM_GROUP, BOOLEAN_TYPE, "否");
            default:
                return null;
        }
    }

    private static String display(String text) {
        return text.length() <= MAX_DISPLAY ? text
            : text.substring(0, Character.isHighSurrogate(text.charAt(MAX_DISPLAY - 1)) ? MAX_DISPLAY - 1 : MAX_DISPLAY) + "…";
    }

    /** 收集受支持的值，并登记无法比较的属性，避免在另一侧误报新增或删除。@author WangYunL */
    private static final class Snapshot {
        final Map<String, Property> values = new TreeMap<>();
        final Set<String> unsupported = new HashSet<>();

        void add(String key, Property property) throws IOException {
            if (values.containsKey(key) || unsupported.contains(key)) {
                throw new IOException("Word 包含同名的文档属性");
            }
            if (property == null) {
                unsupported.add(key);
            } else {
                values.put(key, property);
            }
        }
    }

    /** 先比对完整值，再产生有界的展示数据。@author WangYunL */
    private static final class Property {
        final String label;
        final String group;
        final String type;
        final String value;

        Property(String label, String group, String type, String value) {
            this.label = label;
            this.group = group;
            this.type = type;
            this.value = value;
        }
    }

    /** null 表示此侧不存在该属性，空串是已保存的空值。@author WangYunL */
    public static final class Row {
        public final int number;
        public final String label;
        public final String group;
        public final String operation;
        public final String original;
        public final String revised;
        public final String originalType;
        public final String revisedType;
        public final boolean clipped;

        private Row(int number, Property left, Property right, boolean full) {
            Property property = left == null ? Objects.requireNonNull(right) : left;
            this.number = number;
            label = full ? property.label : display(property.label);
            group = property.group;
            original = value(left, full);
            originalType = left == null ? null : left.type;
            revised = value(right, full);
            revisedType = right == null ? null : right.type;
            operation = operation(left, right);
            clipped = !full && (property.label.length() > MAX_DISPLAY || longValue(left) || longValue(right));
        }

        private static String value(Property property, boolean full) {
            if (property == null) {
                return null;
            }
            return full ? property.value : display(property.value);
        }

        private static boolean longValue(Property property) {
            return property != null && property.value.length() > MAX_DISPLAY;
        }

        private static String operation(Property left, Property right) {
            if (left == null) {
                return ADDED;
            }
            if (right == null) {
                return REMOVED;
            }
            return left.type.equals(right.type) && left.value.equals(right.value) ? "unchanged" : "modified";
        }
    }

    /** 返回当前比较两侧的行及暂未支持的自定义属性数量。@author WangYunL */
    public static final class Result {
        public final List<Row> rows;
        public final int unsupportedOriginal;
        public final int unsupportedRevised;

        private Result(List<Row> rows, int unsupportedOriginal, int unsupportedRevised) {
            this.rows = rows;
            this.unsupportedOriginal = unsupportedOriginal;
            this.unsupportedRevised = unsupportedRevised;
        }
    }
}
