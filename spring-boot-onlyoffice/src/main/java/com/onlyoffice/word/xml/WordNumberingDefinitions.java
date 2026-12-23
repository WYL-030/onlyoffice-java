package com.onlyoffice.word.xml;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.onlyoffice.word.xml.WordFormattingValues.attribute;
import static com.onlyoffice.word.xml.WordFormattingValues.child;
import static com.onlyoffice.word.xml.WordFormattingValues.value;

/** 从编号部件提取实际生效的列表规则，内部编号只用于查找。@author WangYunL */
public final class WordNumberingDefinitions {
    private static final int LEVELS = 9;
    private static final int INVALID = -1;
    private static final String LEVEL = "lvl";
    private static final String LEVEL_INDEX = "ilvl";
    private static final String INSTANCE = "num";
    private static final String NUM_ID = "numId";
    private static final String ABSTRACT_ID = "abstractNumId";
    private static final String LEVEL_OVERRIDE = "lvlOverride";
    private static final String PARAGRAPH_STYLE = "pStyle";
    private static final String STYLE_ID = "styleId";
    private static final String BULLET = "bullet";
    private static final String DECIMAL = "decimal";
    private static final String NONE = "none";
    private static final String NUM_FORMAT = "numFmt";
    private static final String[] FONT_FIELDS = {"ascii", "hAnsi", "eastAsia", "cs"};
    private static final String[] THEME_FIELDS = {"asciiTheme", "hAnsiTheme", "eastAsiaTheme", "cstheme"};
    private static final String[] FONT_LABELS = {"编号西文字体", "编号扩展西文字体", "编号东亚字体", "编号复杂文字字体"};
    private final Map<Integer, Element> abstracts = new HashMap<>(16);
    private final Map<Integer, Element> instances = new HashMap<>(16);
    private final Map<Integer, Instance> resolved = new HashMap<>(16);
    private final WordFormattingStyles styles;

    public WordNumberingDefinitions(Document document, WordFormattingStyles styles) {
        this.styles = styles;
        if (document == null) {
            return;
        }
        for (Node node = document.getDocumentElement().getFirstChild(); node != null; node = node.getNextSibling()) {
            String name = WordMarkPart.wordName(node);
            if ("abstractNum".equals(name)) {
                index(abstracts, (Element) node, ABSTRACT_ID);
            } else if (INSTANCE.equals(name)) {
                index(instances, (Element) node, NUM_ID);
            }
        }
    }

    private static void index(Map<Integer, Element> definitions, Element element, String field) {
        int id = integer(attribute(element, field), INVALID);
        if (id >= 0) {
            definitions.put(id, element);
        }
    }

    /** 空规则表示普通段落，无法解析的引用返回 null，避免把断开的编号引用误判为删除。@author WangYunL */
    public Map<String, String> profile(Element paragraph) {
        Element properties = child(paragraph, "pPr");
        Element direct = child(properties, "numPr");
        String id = value(child(direct, NUM_ID));
        List<Element> chain = id.isEmpty() ? styles.paragraphChain(properties) : Collections.emptyList();
        if (id.isEmpty()) {
            id = inheritedId(chain);
        }
        if (id.isEmpty()) {
            return Collections.emptyMap();
        }
        int key = integer(id, INVALID);
        if (key == 0) {
            return Collections.emptyMap();
        }
        if (key < 0 || !instances.containsKey(key)) {
            return null;
        }
        Instance numbering = resolved.computeIfAbsent(key, this::readInstance);
        String explicitLevel = value(child(direct, LEVEL_INDEX));
        int level = explicitLevel.isEmpty() ? numbering.styleLevel(chain) : integer(explicitLevel, INVALID);
        return level < 0 || level >= LEVELS ? null : numbering.profile(level);
    }

    /** 导出正文时保留各列表实例，不把相邻的独立列表合成同一次计数。@author WangYunL */
    public int listInstance(Element paragraph) {
        Element properties = child(paragraph, "pPr");
        String id = value(child(child(properties, "numPr"), NUM_ID));
        return integer(id.isEmpty() ? inheritedId(styles.paragraphChain(properties)) : id, INVALID);
    }

    /** 获取直接段落或实际编号级别的左缩进，用于独立编号的嵌套列表。@author WangYunL */
    public int leftIndentation(Element paragraph, int key, int depth) {
        Element properties = child(paragraph, "pPr");
        Element direct = child(properties, "ind");
        int indentation = integer(attribute(direct, "left"), INVALID);
        if (indentation >= 0) {
            return indentation;
        }
        if (key < 0 || !instances.containsKey(key) || depth < 0 || depth >= LEVELS) {
            return 0;
        }
        Instance numbering = resolved.computeIfAbsent(key, this::readInstance);
        Element indent = child(child(numbering.level(depth), "pPr"), "ind");
        return integer(attribute(indent, "left"), 0);
    }

    private Instance readInstance(int key) {
        Element instance = instances.get(key);
        int baseId = integer(value(child(instance, ABSTRACT_ID)), INVALID);
        return new Instance(abstracts.get(baseId), instance);
    }

    private static String inheritedId(List<Element> chain) {
        for (int i = chain.size() - 1; i >= 0; i--) {
            Element props = child(child(chain.get(i), "pPr"), "numPr");
            String id = value(child(props, NUM_ID));
            if (!id.isEmpty()) {
                return id;
            }
        }
        return "";
    }

    private static int integer(String value, int fallback) {
        if (value.isEmpty()) {
            return fallback;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException invalid) {
            return fallback;
        }
    }

    private static String property(Element level, String name, String fallback) {
        String setting = value(child(level, name));
        return setting.isEmpty() ? fallback : setting;
    }

    private static String formatLabel(String format) {
        switch (format) {
            case BULLET: return "项目符号";
            case DECIMAL: return "阿拉伯数字";
            case "lowerLetter": return "小写英文字母";
            case "upperLetter": return "大写英文字母";
            case "lowerRoman": return "小写罗马数字";
            case "upperRoman": return "大写罗马数字";
            case NONE: return "不显示编号";
            default: return format;
        }
    }

    private static String suffixLabel(String suffix) {
        switch (suffix) {
            case "tab": return "制表符";
            case "space": return "空格";
            case "nothing": return "无";
            default: return suffix;
        }
    }

    /** 将同一编号实例的每级规则和覆盖值缓存，整篇共享编号的段落可以复用。@author WangYunL */
    private static final class Instance {
        private final Element[] base = new Element[LEVELS];
        private final Element[] overrides = new Element[LEVELS];
        private final Map<Integer, Map<String, String>> profiles = new HashMap<>(16);

        private Instance(Element abstractNumbering, Element instance) {
            index(base, abstractNumbering, LEVEL);
            index(overrides, instance, LEVEL_OVERRIDE);
        }

        private static void index(Element[] target, Element parent, String name) {
            if (parent == null) {
                return;
            }
            for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
                if (name.equals(WordMarkPart.wordName(node))) {
                    Element level = (Element) node;
                    int index = integer(attribute(level, LEVEL_INDEX), INVALID);
                    if (index >= 0 && index < LEVELS) {
                        target[index] = level;
                    }
                }
            }
        }

        private Element level(int index) {
            Element override = child(overrides[index], LEVEL);
            return override == null ? base[index] : override;
        }

        /** 样式中的 ilvl 由编号级别的 pStyle 关联替代，直接段落的 ilvl 优先。@author WangYunL */
        private int styleLevel(List<Element> chain) {
            for (int i = chain.size() - 1; i >= 0; i--) {
                String id = attribute(chain.get(i), STYLE_ID);
                for (int depth = 0; depth < LEVELS; depth++) {
                    if (id.equals(value(child(level(depth), PARAGRAPH_STYLE)))) {
                        return depth;
                    }
                }
            }
            return 0;
        }

        private Map<String, String> profile(int depth) {
            return level(depth) == null ? null : profiles.computeIfAbsent(depth, this::readProfile);
        }

        private Map<String, String> readProfile(int depth) {
            Element level = level(depth);
            Map<String, String> result = new LinkedHashMap<>(16);
            String format = property(level, NUM_FORMAT, DECIMAL);
            String custom = attribute(child(level, NUM_FORMAT), "format");
            String template = value(child(level, "lvlText"));
            boolean legal = legal(level);
            result.put("级别", Integer.toString(depth + 1));
            result.put("类型", custom.isEmpty() ? formatLabel(format) : formatLabel(format) + " " + custom);
            result.put("编号格式", template);
            result.put("编号后跟随", suffixLabel(property(level, "suff", "tab")));
            if (!BULLET.equals(format) && !NONE.equals(format)) {
                result.put("起始值", Integer.toString(start(depth)));
                result.put("重新编号", restart(level, depth));
                result.put("法律样式编号", legal ? "是" : "否");
                addParentRules(result, depth, template, legal);
            }
            addFonts(result, child(child(level, "rPr"), "rFonts"));
            return result;
        }

        private static boolean legal(Element level) {
            Element legal = child(level, "isLgl");
            return legal != null && WordFormattingValues.enabled(value(legal));
        }

        private int start(int depth) {
            int start = integer(value(child(level(depth), "start")), 0);
            return integer(value(child(overrides[depth], "startOverride")), start);
        }

        private static String restart(Element level, int depth) {
            int trigger = integer(value(child(level, "lvlRestart")), depth);
            if (trigger < 0 || trigger > depth) {
                trigger = depth;
            }
            return trigger == 0 ? "不重启" : "遇到第 " + trigger + " 级后";
        }

        private void addParentRules(Map<String, String> result, int depth, String template, boolean legal) {
            for (int i = 0; i < depth; i++) {
                Element parentLevel = level(i);
                int parent = i + 1;
                if (parentLevel != null && template.contains("%" + parent)) {
                    String format = legal ? DECIMAL : property(parentLevel, NUM_FORMAT, DECIMAL);
                    result.put("引用第 " + parent + " 级", formatLabel(format) + "，起始值 " + start(i));
                }
            }
        }

        private static void addFonts(Map<String, String> result, Element fonts) {
            if (fonts == null) {
                return;
            }
            for (int i = 0; i < FONT_FIELDS.length; i++) {
                String theme = attribute(fonts, THEME_FIELDS[i]);
                String face = theme.isEmpty() ? attribute(fonts, FONT_FIELDS[i]) : "主题 " + theme;
                if (!face.isEmpty()) {
                    result.put(FONT_LABELS[i], face);
                }
            }
        }
    }
}
