package com.onlyoffice.word.markdown;

import com.onlyoffice.word.xml.WordNumberingDefinitions;

import org.w3c.dom.Element;

import java.util.HashMap;
import java.util.Map;

/** 将 Word 列表实例和级别映射为 Markdown 列表标记。@author WangYunL */
final class WordMarkdownLists {
    private static final int MAX_DEPTH = 8;
    private static final int INDENT = 360;
    private static final String INDENTATION = "    ";
    private static final String TYPE = "类型";
    private static final String UNNUMBERED = "不显示编号";
    private static final String BULLET = "项目符号";
    private static final int MAX_NUMBER = 999999999;
    private final WordNumberingDefinitions numbering;
    private final Map<String, Integer> numbers = new HashMap<>(16);
    private int baseline = -1;

    WordMarkdownLists(WordNumberingDefinitions numbering) {
        this.numbering = numbering;
    }

    String prefix(Element paragraph) {
        Map<String, String> rule = numbering.profile(paragraph);
        if (rule == null || rule.isEmpty() || UNNUMBERED.equals(rule.get(TYPE))) {
            baseline = -1;
            return "";
        }
        int instance = numbering.listInstance(paragraph);
        int level = Integer.parseInt(rule.get("级别")) - 1;
        int indentation = numbering.leftIndentation(paragraph, instance, level);
        baseline = baseline < 0 ? indentation : Math.min(baseline, indentation);
        int depth = Math.min(MAX_DEPTH, Math.max(level, (indentation - baseline) / INDENT));
        StringBuilder prefix = new StringBuilder();
        for (int index = 0; index < depth; index++) {
            prefix.append(INDENTATION);
        }
        if (BULLET.equals(rule.get(TYPE))) {
            return prefix.append("- ").toString();
        }
        String key = instance + ":" + level;
        int start = Math.max(0, Integer.parseInt(rule.getOrDefault("起始值", "1")));
        int number = numbers.getOrDefault(key, Math.min(start, MAX_NUMBER));
        numbers.put(key, Math.min(number + 1, MAX_NUMBER));
        for (int nested = level + 1; nested <= MAX_DEPTH; nested++) {
            numbers.remove(instance + ":" + nested);
        }
        return prefix.append(number).append(". ").toString();
    }
}
