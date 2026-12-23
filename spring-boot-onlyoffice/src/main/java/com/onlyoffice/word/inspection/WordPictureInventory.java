package com.onlyoffice.word.inspection;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.onlyoffice.word.xml.WordComparisonScope;
import com.onlyoffice.word.xml.WordMarkPart;

import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.util.ArrayList;
import java.util.List;

/** 核对 DOCX 中已保存的内嵌和浮动图片说明，不读取图像数据。@author WangYunL */
public final class WordPictureInventory {
    private static final String DRAWING = "http://schemas.openxmlformats.org/drawingml/2006/";
    private static final String STRICT_DRAWING = "http://purl.oclc.org/ooxml/drawingml/";
    private static final String MC = "http://schemas.openxmlformats.org/markup-compatibility/2006";
    private static final String DECORATIVE = "http://schemas.microsoft.com/office/drawing/2017/decorative";
    private static final String WORD_DRAWING = "wordprocessingDrawing";
    private static final String PICTURE = "picture";
    private static final String PARAGRAPH = "p";
    private static final String DELETION = "del";
    private static final String MOVE_FROM = "moveFrom";
    private static final String ALTERNATE_CONTENT = "AlternateContent";
    private static final int MAX_ENTRIES = 2000;
    private static final int MAX_TEXT = 512;
    public final List<Entry> entries = new ArrayList<>();
    public boolean truncated;

    void append(WordMarkPart part, WordComparisonScope scope, String name) {
        for (int index = 0; index < part.paragraphCount() && !truncated; index++) {
            scan(part.paragraphElement(index), scope.at(part, index), index, name);
        }
    }

    /** 同一段落内只遍历自己的内容，嵌套文本框段落由原有段落投影单独处理。@author WangYunL */
    private void scan(Element parent, WordComparisonScope scope, int index, String part) {
        if (parent == null) {
            return;
        }
        for (Node node = parent.getFirstChild(); node != null && !truncated; node = node.getNextSibling()) {
            if (node instanceof Element) {
                inspect((Element) node, scope, index, part);
            }
        }
    }

    private void inspect(Element element, WordComparisonScope scope, int index, String part) {
        String word = WordMarkPart.wordName(element);
        if (PARAGRAPH.equals(word) || DELETION.equals(word) || MOVE_FROM.equals(word)) {
            return;
        }
        if (MC.equals(element.getNamespaceURI()) && ALTERNATE_CONTENT.equals(element.getLocalName())) {
            Element choice = child(element, "Choice", MC);
            scan(choice == null ? child(element, "Fallback", MC) : choice, scope, index, part);
            return;
        }
        if (isPictureHost(element)) {
            Element picture = picture(element);
            if (picture != null) {
                add(element, picture, scope, index, part);
            }
        }
        scan(element, scope, index, part);
    }

    private static boolean isPictureHost(Element element) {
        String name = element.getLocalName();
        return ("inline".equals(name) || "anchor".equals(name)) && drawing(element, WORD_DRAWING);
    }

    private static Element picture(Element host) {
        Element graphic = drawingChild(host, "graphic", "main");
        Element data = drawingChild(graphic, "graphicData", "main");
        return drawingChild(data, "pic", PICTURE);
    }

    private void add(Element host, Element picture, WordComparisonScope scope, int index, String part) {
        if (entries.size() == MAX_ENTRIES) {
            truncated = true;
            return;
        }
        Element properties = drawingChild(host, "docPr", WORD_DRAWING);
        Element inner = drawingChild(drawingChild(picture, "nvPicPr", PICTURE), "cNvPr", PICTURE);
        entries.add(new Entry(entries.size() + 1, index, scope, properties, inner, part));
    }

    private static Element drawingChild(Element parent, String name, String kind) {
        Element match = child(parent, name, DRAWING + kind);
        return match == null ? child(parent, name, STRICT_DRAWING + kind) : match;
    }

    private static boolean drawing(Element node, String kind) {
        return (DRAWING + kind).equals(node.getNamespaceURI()) || (STRICT_DRAWING + kind).equals(node.getNamespaceURI());
    }

    private static Element child(Element parent, String name, String namespace) {
        if (parent != null) {
            for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
                if (namespace.equals(node.getNamespaceURI()) && name.equals(node.getLocalName())) {
                    return (Element) node;
                }
            }
        }
        return null;
    }

    private static String property(Element primary, Element fallback, String key) {
        String value = attribute(primary, key);
        return value.isEmpty() ? attribute(fallback, key) : value;
    }

    private static String attribute(Element element, String key) {
        String value = element == null ? "" : element.getAttribute(key).trim();
        return value.codePoints().allMatch(point -> Character.isWhitespace(point) || Character.isSpaceChar(point)) ? "" : value;
    }

    private static String excerpt(String value) {
        return value.codePointCount(0, value.length()) <= MAX_TEXT ? value
            : value.substring(0, value.offsetByCodePoints(0, MAX_TEXT)) + "…";
    }

    private static boolean decorative(Element element) {
        if (element == null) {
            return false;
        }
        NodeList markers = element.getElementsByTagNameNS(DECORATIVE, "decorative");
        for (int index = 0; index < markers.getLength(); index++) {
            String flag = attribute((Element) markers.item(index), "val");
            if ("1".equals(flag) || "true".equals(flag)) {
                return true;
            }
        }
        return false;
    }

    /** 清单显示说明状态、位置和最多 512 个字符的属性节选。@author WangYunL */
    public static final class Entry {
        public final int number;
        public final int paragraph;
        public final String scope;
        public final String name;
        public final String title;
        public final String description;
        public final String state;
        public final boolean locatable;
        public final boolean canEditDescription;
        /** 图片的原始 XML 节点，仅供内部处理，不写入 JSON。@author WangYunL 2026-12-23 */
        @JsonIgnore
        public final Element descriptor;
        @JsonIgnore
        public final String part;

        private Entry(int number, int index, WordComparisonScope position, Element primary, Element inner, String part) {
            this.number = number;
            paragraph = index + 1;
            scope = position.label;
            name = excerpt(property(primary, inner, "name"));
            title = excerpt(property(primary, inner, "title"));
            description = excerpt(property(primary, inner, "descr"));
            state = state(primary, inner);
            locatable = position == WordComparisonScope.BODY || position == WordComparisonScope.TABLE;
            // 说明统一写在 Word 宿主属性节点，备用属性继续用于读取原有说明。@author WangYunL
            descriptor = primary;
            this.part = part;
            canEditDescription = primary != null && description.isEmpty() && !"decorative".equals(state);
        }

        private String state(Element primary, Element inner) {
            if (decorative(primary) || decorative(inner)) {
                return "decorative";
            }
            if (!description.isEmpty()) {
                return "described";
            }
            return title.isEmpty() ? "missing" : "title-only";
        }
    }
}
