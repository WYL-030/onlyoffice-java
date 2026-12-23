package com.onlyoffice.word.inspection;

import com.onlyoffice.word.comparison.WordContentControlPart;
import com.onlyoffice.word.xml.WordComparisonScope;
import com.onlyoffice.word.xml.WordMarkPart;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 将保存的内容控件配置投影为单份文档检查清单。@author WangYunL */
final class WordControlInventory {
    private static final int MAX_ENTRIES = 3000;
    private static final int MAX_FIELD_LENGTH = 1024;
    final List<Entry> entries = new ArrayList<>();

    void append(WordMarkPart part, WordComparisonScope scope) {
        for (WordContentControlPart.Control control : WordContentControlPart.read(part)) {
            if (entries.size() >= MAX_ENTRIES) {
                throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "文档内容控件数量超过单次检查上限");
            }
            entries.add(new Entry(entries.size() + 1, scope.at(part, control.paragraph()), control));
        }
    }

    static boolean hasPosition(WordContentControlPart.Control control) {
        return control.paragraph() >= 0 && control.offset() >= 0;
    }

    private static String excerpt(String value) {
        return value.length() <= MAX_FIELD_LENGTH ? value : value.substring(0,
            Character.isHighSurrogate(value.charAt(MAX_FIELD_LENGTH - 1)) ? MAX_FIELD_LENGTH - 1 : MAX_FIELD_LENGTH) + "…";
    }

    /** 返回顺序与原文定位使用同一个扫描器，部件内段落从一开始编号。@author WangYunL */
    static final class Entry {
        public final int number;
        public final String scope;
        public final int paragraph;
        public final String type;
        public final String placement;
        public final String title;
        public final String tag;
        public final String lock;
        public final boolean placeholder;
        public final boolean bound;
        public final String bindingPath;
        public final String extendedBindingPath;
        public final boolean locatable;

        Entry(int number, WordComparisonScope scope, WordContentControlPart.Control control) {
            Map<String, String> values = control.settings.values;
            this.number = number;
            this.scope = scope.label;
            paragraph = hasPosition(control) ? control.paragraph() + 1 : 0;
            type = values.get("控件类型");
            placement = values.get("放置范围");
            title = excerpt(control.settings.title);
            tag = control.settings.tag;
            lock = excerpt(values.get("锁定"));
            placeholder = values.containsKey("显示占位内容");
            bindingPath = excerpt(values.getOrDefault("绑定 XPath", ""));
            extendedBindingPath = excerpt(values.getOrDefault("扩展绑定 XPath", ""));
            bound = values.containsKey("绑定 XPath") || values.containsKey("扩展绑定 XPath");
            locatable = paragraph > 0 && (scope == WordComparisonScope.BODY || scope == WordComparisonScope.TABLE);
        }
    }
}
