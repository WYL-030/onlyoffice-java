package com.onlyoffice.word.xml;

import com.fasterxml.jackson.annotation.JsonIgnore;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 解析文档默认格式及段落、字符样式继承，直接游程格式最后覆盖。@author WangYunL */
public final class WordFormattingStyles {
    private static final int MAX_CHAIN = 64;
    private static final String PARAGRAPH_STYLE = "paragraph";
    private static final String CHARACTER_STYLE = "character";
    private static final String OUTLINE = "outlineLvl";
    private static final int OUTLINE_LEVELS = 9;
    private final Map<String, Element> styles = new HashMap<>();
    private final Map<String, List<Element>> chains = new HashMap<>();
    private final Map<WordFormattingValues.Field, String> defaults = new EnumMap<>(WordFormattingValues.Field.class);
    private final String defaultAlignment;
    private final int defaultOutline;
    private String paragraphStyle = "";

    public WordFormattingStyles(Document document) {
        Element root = document == null ? null : document.getDocumentElement();
        Element props = WordFormattingValues.child(root, "docDefaults");
        Element run = WordFormattingValues.child(WordFormattingValues.child(props, "rPrDefault"), "rPr");
        WordFormattingValues.run(defaults, run, false);
        Element paragraph = WordFormattingValues.child(WordFormattingValues.child(props, "pPrDefault"), "pPr");
        defaultAlignment = WordFormattingValues.value(WordFormattingValues.child(paragraph, "jc"));
        defaultOutline = outlineValue(WordFormattingValues.child(paragraph, OUTLINE));
        if (root != null) {
            readStyles(root);
        }
    }

    private void readStyles(Element root) {
        for (Node node = root.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (!"style".equals(WordMarkPart.wordName(node))) {
                continue;
            }
            Element style = (Element) node;
            String type = WordFormattingValues.attribute(style, "type");
            if (!PARAGRAPH_STYLE.equals(type) && !CHARACTER_STYLE.equals(type)) {
                continue;
            }
            String id = WordFormattingValues.attribute(style, "styleId");
            if (!id.isEmpty()) {
                styles.put(type + id, style);
                String selected = WordFormattingValues.attribute(style, "default");
                if (PARAGRAPH_STYLE.equals(type) && !selected.isEmpty() && WordFormattingValues.enabled(selected)) {
                    paragraphStyle = id;
                }
            }
        }
    }

    public Paragraph paragraph(Element node, List<WordMarkRun> runs) {
        Element props = WordFormattingValues.child(node, "pPr");
        Map<WordFormattingValues.Field, String> base = new EnumMap<>(defaults);
        String alignment = defaultAlignment;
        for (Element style : paragraphChain(props)) {
            WordFormattingValues.run(base, WordFormattingValues.child(style, "rPr"), true);
            alignment = alignment(WordFormattingValues.child(style, "pPr"), alignment);
        }
        List<Span> spans = new ArrayList<>(runs.size());
        for (WordMarkRun run : runs) {
            Element direct = WordFormattingValues.child(run.element(), "rPr");
            Map<WordFormattingValues.Field, String> profile = direct == null ? base : withRun(base, direct);
            spans.add(new Span(run, profile));
        }
        return new Paragraph(WordFormattingValues.alignment(alignment(props, alignment)), spans);
    }

    /** 列表编号和正文格式共用段落样式继承链，由基础样式排到当前样式。@author WangYunL */
    List<Element> paragraphChain(Element properties) {
        String id = WordFormattingValues.value(WordFormattingValues.child(properties, "pStyle"));
        return chain(PARAGRAPH_STYLE, id.isEmpty() ? paragraphStyle : id);
    }

    /** 标题级别按段落直接设置、派生样式、基础样式与默认值依次读取。@author WangYunL */
    public int outlineLevel(Element paragraph) {
        Element properties = WordFormattingValues.child(paragraph, "pPr");
        Element direct = WordFormattingValues.child(properties, OUTLINE);
        if (direct != null) {
            return outlineValue(direct);
        }
        List<Element> chain = paragraphChain(properties);
        for (int i = chain.size() - 1; i >= 0; i--) {
            Element level = WordFormattingValues.child(WordFormattingValues.child(chain.get(i), "pPr"), OUTLINE);
            if (level != null) {
                return outlineValue(level);
            }
        }
        return defaultOutline;
    }

    private static int outlineValue(Element level) {
        try {
            int value = Integer.parseInt(WordFormattingValues.value(level).trim());
            return value >= 0 && value < OUTLINE_LEVELS ? value + 1 : 0;
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private Map<WordFormattingValues.Field, String> withRun(Map<WordFormattingValues.Field, String> base, Element direct) {
        Map<WordFormattingValues.Field, String> merged = new EnumMap<>(base);
        String id = WordFormattingValues.value(WordFormattingValues.child(direct, "rStyle"));
        for (Element style : chain(CHARACTER_STYLE, id)) {
            WordFormattingValues.run(merged, WordFormattingValues.child(style, "rPr"), true);
        }
        WordFormattingValues.run(merged, direct, false);
        return merged;
    }

    private List<Element> chain(String type, String id) {
        if (!styles.containsKey(type + id)) {
            return Collections.emptyList();
        }
        return chains.computeIfAbsent(type + id, key -> buildChain(type, id));
    }

    private List<Element> buildChain(String type, String id) {
        List<Element> result = new ArrayList<>();
        Set<String> visited = new HashSet<>();
        String cursor = id;
        while (!cursor.isEmpty() && result.size() < MAX_CHAIN && visited.add(cursor)) {
            Element style = styles.get(type + cursor);
            if (style == null) {
                break;
            }
            result.add(style);
            cursor = WordFormattingValues.value(WordFormattingValues.child(style, "basedOn"));
        }
        Collections.reverse(result);
        return result;
    }

    private static String alignment(Element properties, String fallback) {
        String value = WordFormattingValues.value(WordFormattingValues.child(properties, "jc"));
        return value.isEmpty() ? fallback : value;
    }

    /** 段落格式以及按 UTF-16 排列的各游程生效格式。@author WangYunL */
    public static final class Paragraph {
        /** 段落对齐方式，仅供内部处理，不写入 JSON。@author WangYunL 2026-12-23 */
        @JsonIgnore
        public final String alignment;
        @JsonIgnore
        public final List<Span> spans;

        private Paragraph(String alignment, List<Span> spans) {
            this.alignment = alignment;
            this.spans = spans;
        }

        public int spanAt(int offset) {
            int low = 0;
            int high = spans.size();
            while (low < high) {
                int mid = (low + high) >>> 1;
                if (spans.get(mid).end <= offset) {
                    low = mid + 1;
                } else {
                    high = mid;
                }
            }
            return low;
        }
    }

    /** 每个游程的结束偏移和生效属性，空游程不占位置。@author WangYunL */
    public static final class Span {
        @JsonIgnore
        public final int end;
        @JsonIgnore
        public final Map<WordFormattingValues.Field, String> values;

        private Span(WordMarkRun run, Map<WordFormattingValues.Field, String> values) {
            end = run.end();
            this.values = values;
        }
    }
}
