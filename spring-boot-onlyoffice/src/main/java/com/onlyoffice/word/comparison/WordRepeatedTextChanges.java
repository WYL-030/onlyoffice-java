package com.onlyoffice.word.comparison;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 在同次比较内标记前后全文分别相同的文字改动。@author WangYunL */
final class WordRepeatedTextChanges {
    private WordRepeatedTextChanges() {
    }

    static void annotate(List<Map<String, String>> changes, Map<String, ComparisonTextContext> contexts) {
        Map<List<String>, Map<String, String>> firstByText = new HashMap<>(16);
        for (Map<String, String> change : changes) {
            if (!"text".equals(change.get("type")) || "true".equals(change.get("whitespaceOnly"))) {
                continue;
            }
            ComparisonTextContext context = contexts.get(change.get("id"));
            if (context == null) {
                continue;
            }
            List<String> pair = Arrays.asList(context.changedText(true), context.changedText(false));
            Map<String, String> first = firstByText.putIfAbsent(pair, change);
            if (first != null) {
                String group = first.get("id");
                first.put("repeatedTextGroup", group);
                change.put("repeatedTextGroup", group);
            }
        }
    }
}
