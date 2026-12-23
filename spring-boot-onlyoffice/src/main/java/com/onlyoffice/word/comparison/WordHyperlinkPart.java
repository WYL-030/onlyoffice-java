package com.onlyoffice.word.comparison;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.onlyoffice.word.xml.WordFormattingValues;
import com.onlyoffice.word.xml.WordMarkPart;
import com.onlyoffice.word.xml.WordMarkRun;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 将 DOCX 可见游程上的超链接解析为实际目标及文字范围。@author WangYunL */
public final class WordHyperlinkPart {
    private static final String LINK = "hyperlink";
    private static final int MAX_VALUE = 2048;
    private static final int MAX_SPANS = 20000;
    private static final int INITIAL_RELATIONSHIPS = 16;
    private static final String RELATIONSHIP = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    private static final String STRICT_RELATIONSHIP = "http://purl.oclc.org/ooxml/officeDocument/relationships";
    private final Map<Integer, List<Span>> paragraphs = new HashMap<>();
    private final List<Span> all = new ArrayList<>();

    public WordHyperlinkPart(WordMarkPart part, Document relationships) {
        if (!containsLinks(part.document())) {
            return;
        }
        Map<String, String> targets = targets(relationships);
        for (int paragraph = 0; paragraph < part.paragraphCount(); paragraph++) {
            readParagraph(paragraph, part, targets);
        }
    }

    public List<Span> spans(int paragraph) {
        return paragraphs.getOrDefault(paragraph, Collections.emptyList());
    }

    public List<Span> all() {
        return all;
    }

    private void readParagraph(int index, WordMarkPart part, Map<String, String> targets) {
        Element paragraph = part.paragraphElement(index);
        Element previousLink = null;
        Span previousSpan = null;
        for (WordMarkRun run : part.paragraphRuns(index)) {
            Element link = wrapper(run.element(), paragraph);
            if (link != null && link == previousLink && previousSpan.end == run.start()) {
                previousSpan.end = run.end();
            } else if (link != null) {
                if (all.size() >= MAX_SPANS) {
                    throw MarkedDocxPair.tooLarge();
                }
                previousSpan = new Span(all.size() + 1, index, run.start(), run.end(), destination(link, targets));
                all.add(previousSpan);
                paragraphs.computeIfAbsent(index, key -> new ArrayList<>()).add(previousSpan);
            }
            previousLink = link;
        }
    }

    private static boolean containsLinks(Document document) {
        if (document == null) {
            return false;
        }
        String namespace = document.getDocumentElement().getNamespaceURI();
        return document.getElementsByTagNameNS(namespace, LINK).getLength() > 0;
    }

    private static Element wrapper(Element run, Element paragraph) {
        for (Node node = run.getParentNode(); node != null && node != paragraph; node = node.getParentNode()) {
            if (LINK.equals(WordMarkPart.wordName(node))) {
                return (Element) node;
            }
        }
        return null;
    }

    private static Map<String, String> targets(Document document) {
        Map<String, String> values = new HashMap<>(INITIAL_RELATIONSHIPS);
        if (document != null) {
            for (Node node = document.getDocumentElement().getFirstChild(); node != null; node = node.getNextSibling()) {
                if (node instanceof Element) {
                    Element relationship = (Element) node;
                    String type = relationship.getAttribute("Type");
                    if ((RELATIONSHIP + "/" + LINK).equals(type) || (STRICT_RELATIONSHIP + "/" + LINK).equals(type)) {
                        values.put(relationship.getAttribute("Id"), relationship.getAttribute("Target"));
                    }
                }
            }
        }
        return values;
    }

    private static Destination destination(Element link, Map<String, String> targets) {
        String id = link.getAttributeNS(RELATIONSHIP, "id");
        if (id.isEmpty()) {
            id = link.getAttributeNS(STRICT_RELATIONSHIP, "id");
        }
        String target = id.isEmpty() ? "" : targets.getOrDefault(id, "");
        String bookmark = WordFormattingValues.attribute(link, "anchor");
        String location = WordFormattingValues.attribute(link, "docLocation");
        String tip = WordFormattingValues.attribute(link, "tooltip");
        return new Destination(!id.isEmpty(), target, bookmark, location, tip);
    }

    private static String excerpt(String value) {
        if (value.length() <= MAX_VALUE) {
            return value;
        }
        int end = Character.isHighSurrogate(value.charAt(MAX_VALUE - 1)) ? MAX_VALUE - 1 : MAX_VALUE;
        return value.substring(0, end) + "…";
    }

    /** 相同的链接可能由多个字号和样式游程组成，范围内只读取一个目标。@author WangYunL */
    public static final class Span {
        final int serial;
        /** 超链接所在的段落序号，仅供内部处理，不写入 JSON。@author WangYunL 2026-12-23 */
        @JsonIgnore
        public final int paragraph;
        @JsonIgnore
        public final int start;
        @JsonIgnore
        public final Destination destination;
        int end;
        boolean seen;

        /**
         * 读取合并相邻游程后的超链接结束位置。
         *
         * @return 段内结束偏移量，不含该位置
         * @author WangYunL
         * @since 2026-12-23
         */
        public int end() {
            return end;
        }

        private Span(int serial, int paragraph, int start, int end, Destination destination) {
            this.serial = serial;
            this.paragraph = paragraph;
            this.start = start;
            this.end = end;
            this.destination = destination;
        }
    }

    /** 关系编号仅用于读取目标，比较和显示使用实际目标、位置及提示文字。@author WangYunL */
    public static final class Destination {
        @JsonIgnore
        public final boolean relation;
        @JsonIgnore
        public final String target;
        @JsonIgnore
        public final String bookmark;
        final String location;
        final String tip;

        private Destination(boolean relation, String target, String bookmark, String location, String tip) {
            this.relation = relation;
            this.target = target;
            this.bookmark = bookmark;
            this.location = location;
            this.tip = tip;
        }

        boolean same(Destination other) {
            return other != null && relation == other.relation && target.equals(other.target)
                && bookmark.equals(other.bookmark) && location.equals(other.location) && tip.equals(other.tip);
        }

        public String describe() {
            String reference = relation ? target : "文档内";
            if (reference.isEmpty()) {
                reference = "链接目标不可读";
            }
            StringBuilder text = new StringBuilder(excerpt(reference));
            if (!bookmark.isEmpty()) {
                text.append(" · 书签 ").append(excerpt(bookmark));
            }
            if (!location.isEmpty()) {
                text.append(" · 位置 ").append(excerpt(location));
            }
            if (!tip.isEmpty()) {
                text.append(" · 提示 ").append(excerpt(tip));
            }
            return text.toString();
        }
    }
}
