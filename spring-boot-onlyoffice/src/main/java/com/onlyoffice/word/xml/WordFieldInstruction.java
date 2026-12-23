package com.onlyoffice.word.xml;

import com.fasterxml.jackson.annotation.JsonIgnore;

import java.util.Locale;
import java.util.Objects;

/** 域指令用于比较和纯文本展示，等值规则保留引号中的原始参数。@author WangYunL */
public final class WordFieldInstruction {
    public static final String NESTED_LABEL = "{嵌套域}";
    private static final int MAX_EXCERPT = 1600;
    final int order;
    /** 域指令所在的段落序号，仅供内部处理，不写入 JSON。@author WangYunL 2026-12-23 */
    @JsonIgnore
    public final int paragraph;
    @JsonIgnore
    public final int offset;
    @JsonIgnore
    public final int depth;
    @JsonIgnore
    public final String type;
    private final String code;
    private final boolean locked;
    private final boolean dirty;

    public WordFieldInstruction(int order, int paragraph, int offset, int depth, String raw, boolean locked, boolean dirty) {
        this.order = order;
        this.paragraph = paragraph;
        this.offset = offset;
        this.depth = depth;
        code = normalize(raw);
        int split = code.indexOf(' ');
        type = code.startsWith("=") ? "FORMULA" : (split < 0 ? code : code.substring(0, split));
        this.locked = locked;
        this.dirty = dirty;
    }

    boolean isEmpty() {
        return code.isEmpty();
    }

    /** 供只读检查工具解析已经规范化的域参数。@author WangYunL */
    public String code() {
        return code;
    }

    /** 已保存的域指令及状态供结构检查使用。@author WangYunL */
    public String displayCode() {
        return excerpt(code);
    }

    public boolean locked() {
        return locked;
    }

    public boolean dirty() {
        return dirty;
    }

    /** 规范化等价域的编码，定位偏移由各自原文保存。@author WangYunL */
    public String identity() {
        return depth + "\0" + locked + "\0" + dirty + "\0" + code;
    }

    public boolean same(WordFieldInstruction other) {
        return Objects.equals(code, other.code) && locked == other.locked && dirty == other.dirty;
    }

    public String describe() {
        return excerpt(code) + "\n" + (locked ? "域已锁定" : "域可更新") + " · " + (dirty ? "结果待更新" : "未标记待更新");
    }

    public String labelType() {
        return type.length() > 24 ? "自定义域" : type;
    }

    private static String excerpt(String value) {
        if (value.length() <= MAX_EXCERPT) {
            return value;
        }
        int end = Character.isHighSurrogate(value.charAt(MAX_EXCERPT - 1)) ? MAX_EXCERPT - 1 : MAX_EXCERPT;
        return value.substring(0, end) + "…";
    }

    private static String normalize(String raw) {
        StringBuilder text = new StringBuilder(raw.length());
        boolean quoted = false;
        boolean escaped = false;
        boolean space = false;
        for (int index = 0; index < raw.length(); index++) {
            char symbol = raw.charAt(index);
            boolean whitespace = Character.isWhitespace(symbol) || Character.isSpaceChar(symbol);
            if (!quoted && whitespace) {
                space = text.length() > 0;
                escaped = false;
                continue;
            }
            if (space) {
                text.append(' ');
                space = false;
            }
            if (symbol == '"' && !escaped) {
                quoted = !quoted;
            }
            escaped = symbol == '\\' && !escaped;
            text.append(symbol);
        }
        int end = 0;
        while (end < text.length() && Character.isLetter(text.charAt(end))) {
            end++;
        }
        return text.substring(0, end).toUpperCase(Locale.ROOT) + text.substring(end);
    }
}
