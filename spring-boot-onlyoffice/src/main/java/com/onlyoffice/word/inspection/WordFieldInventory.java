package com.onlyoffice.word.inspection;

import com.onlyoffice.word.xml.WordComparisonScope;
import com.onlyoffice.word.xml.WordFieldInstruction;
import com.onlyoffice.word.xml.WordFieldPart;
import com.onlyoffice.word.xml.WordMarkPart;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;

/** 独立域清单复用比较工具的域解析和正文位置。@author WangYunL */
final class WordFieldInventory {
    private static final int MAX_ENTRIES = 3000;
    final List<Entry> entries = new ArrayList<>();

    void append(WordMarkPart part, WordComparisonScope scope) {
        for (WordFieldInstruction field : WordFieldPart.read(part)) {
            if (entries.size() >= MAX_ENTRIES) {
                throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "文档域数量超过单次检查上限");
            }
            entries.add(new Entry(entries.size() + 1, scope.at(part, field.paragraph), field));
        }
    }

    /** 显示保存的域状态，正文条目可跳转到原文位置。@author WangYunL */
    static final class Entry {
        public final int number;
        public final String scope;
        public final int paragraph;
        public final String type;
        public final String instruction;
        public final boolean locked;
        public final boolean dirty;
        public final boolean locatable;

        Entry(int number, WordComparisonScope scope, WordFieldInstruction field) {
            this.number = number;
            this.scope = scope.label;
            paragraph = field.paragraph + 1;
            type = field.labelType();
            instruction = field.displayCode();
            locked = field.locked();
            dirty = field.dirty();
            locatable = scope == WordComparisonScope.BODY || scope == WordComparisonScope.TABLE;
        }
    }
}
