package com.onlyoffice.word.inspection;

import com.onlyoffice.word.comparison.WordHyperlinkPart;
import com.onlyoffice.word.xml.WordComparisonScope;
import com.onlyoffice.word.xml.WordFieldInstruction;
import com.onlyoffice.word.xml.WordFieldPart;
import com.onlyoffice.word.xml.WordMarkPart;

import org.w3c.dom.Document;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 汇总 Word 各部件的超链接和 HYPERLINK 域，定位复用正文书签清单。@author WangYunL */
public final class WordLinkInventory {
    private static final int MAX_LABEL = 240;
    private static final int MAX_ADDRESS = 2048;
    private static final String DOCUMENT = "document";
    private static final String HYPERLINK = "HYPERLINK";
    private static final char ESCAPE = 92;
    private final Map<String, String> bookmarks = new HashMap<>(32);
    final List<Link> entries = new ArrayList<>();

    WordLinkInventory(Document body) {
        WordSavedBookmarks.list(body).forEach(item -> bookmarks.put(item.name.toLowerCase(Locale.ROOT), item.name));
    }

    void append(WordMarkPart part, WordComparisonScope scope, Document relationships) {
        List<String> paragraphs = part.texts();
        List<Link> results = new ArrayList<>();
        for (WordHyperlinkPart.Span span : new WordHyperlinkPart(part, relationships).all()) {
            WordHyperlinkPart.Destination address = span.destination;
            String label = paragraphs.get(span.paragraph).substring(span.start, span.end());
            results.add(link(span.paragraph, span.start, label, address.target, address.bookmark, address.describe(),
                "文字链接", address.relation));
        }
        for (WordFieldInstruction instruction : WordFieldPart.read(part)) {
            if (HYPERLINK.equals(instruction.type)) {
                FieldUrl address = fieldUrl(instruction.code());
                results.add(link(instruction.paragraph, instruction.offset, paragraphs.get(instruction.paragraph), address.target,
                    address.bookmark, instruction.describe(), "超链接域", !address.target.isEmpty()));
            }
        }
        results.sort(Comparator.comparingInt((Link item) -> item.paragraph).thenComparingInt(item -> item.offset));
        for (Link item : results) {
            item.number = entries.size() + 1;
            item.scope = scope.at(part, item.paragraph - 1).label;
            entries.add(item);
        }
    }

    private Link link(int paragraph, int offset, String text, String target, String anchor, String detail,
                      String source, boolean external) {
        if (external) {
            String address = target.isEmpty() ? "" : target + (anchor.isEmpty() ? "" : "#" + anchor);
            return new Link(paragraph, offset, text, source, "external", address, "", detail,
                target.isEmpty() ? "外链关系缺少地址" : "已保存外链地址");
        }
        if (anchor.isEmpty()) {
            return new Link(paragraph, offset, text, source, DOCUMENT, "", "", detail, "未指定书签");
        }
        String actual = bookmarks.getOrDefault(anchor.toLowerCase(Locale.ROOT), "");
        return new Link(paragraph, offset, text, source, DOCUMENT, anchor, actual, detail,
            actual.isEmpty() ? "未匹配到唯一正文书签" : "已找到书签");
    }

    /** 读取 HYPERLINK 的常见地址及目标书签参数，复杂嵌套指令仍保留在详细信息中。@author WangYunL */
    private static FieldUrl fieldUrl(String code) {
        if (code.contains(WordFieldInstruction.NESTED_LABEL)) {
            return new FieldUrl("", "");
        }
        List<String> tokens = tokens(code.substring(HYPERLINK.length()));
        String address = "";
        String anchor = "";
        for (int index = 0; index < tokens.size(); index++) {
            String token = tokens.get(index);
            if (token.length() == 2 && token.charAt(0) == ESCAPE) {
                char option = Character.toLowerCase(token.charAt(1));
                if (option == 'l' && index + 1 < tokens.size()) {
                    anchor = tokens.get(++index);
                } else if (option == 'o' || option == 't' || option == '*') {
                    index++;
                }
            } else if (address.isEmpty()) {
                address = token;
            }
        }
        return new FieldUrl(address, anchor);
    }

    /** 取消链接时复用清单中的地址判定，文档内部书签不属于外链。@author WangYunL */
    public static boolean externalField(String raw) {
        WordFieldInstruction instruction = new WordFieldInstruction(0, 0, 0, 0, raw, false, false);
        return HYPERLINK.equals(instruction.type) && !fieldUrl(instruction.code()).target.isEmpty();
    }

    private static List<String> tokens(String value) {
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean quoted = false;
        for (int index = 0; index < value.length(); index++) {
            char symbol = value.charAt(index);
            boolean escapedQuote = symbol == ESCAPE && index + 1 < value.length() && value.charAt(index + 1) == '"';
            if (quoted && escapedQuote) {
                current.append(value.charAt(++index));
            } else if (symbol == '"') {
                quoted = !quoted;
            } else if (!quoted && Character.isWhitespace(symbol)) {
                addToken(tokens, current);
            } else {
                current.append(symbol);
            }
        }
        addToken(tokens, current);
        return tokens;
    }

    private static void addToken(List<String> tokens, StringBuilder current) {
        if (current.length() > 0) {
            tokens.add(current.toString());
            current.setLength(0);
        }
    }

    private static String excerpt(String value, int limit) {
        return value.codePointCount(0, value.length()) <= limit ? value
            : value.substring(0, value.offsetByCodePoints(0, limit)) + "…";
    }

    /** 外链不执行请求，唯一可定位的内部书签才交给只读导航。@author WangYunL */
    static final class Link {
        public int number;
        public String scope;
        public final int paragraph;
        public final String text;
        public final String source;
        public final String kind;
        public final String address;
        public final String bookmark;
        public final String details;
        public final String status;
        private final int offset;

        private Link(int paragraph, int offset, String text, String source, String kind, String address,
                     String bookmark, String detail, String status) {
            this.paragraph = paragraph + 1;
            this.offset = offset;
            this.text = excerpt(text, MAX_LABEL);
            this.source = source;
            this.kind = kind;
            this.address = excerpt(address, MAX_ADDRESS);
            this.bookmark = bookmark;
            this.details = excerpt(detail, MAX_ADDRESS);
            this.status = status;
        }
    }

    /** 保存域内的地址与本地书签名称。@author WangYunL */
    private static final class FieldUrl {
        private final String target;
        private final String bookmark;

        private FieldUrl(String target, String bookmark) {
            this.target = target;
            this.bookmark = bookmark;
        }
    }
}
