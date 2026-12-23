package com.onlyoffice.word.xml;

import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** 为比较副本添加零排版占用的范围书签，保留输入文档已有名称和编号。@author WangYunL */
public final class WordNavigationBookmarks {
    private static final String START = "bookmarkStart";
    private static final String END = "bookmarkEnd";
    private static final String PARAGRAPH_PROPERTIES = "pPr";
    private final WordMarkPart part;
    private final String prefix;
    private final Map<Integer, String> paragraphs = new HashMap<>();
    private final Map<String, Integer> positions = new HashMap<>();
    private final Set<String> names = new HashSet<>();
    private final Set<String> identifiers = new HashSet<>();
    private final Map<Integer, List<Run>> runs = new HashMap<>();
    private int serial;

    public WordNavigationBookmarks(WordMarkPart part, String prefix) {
        this.part = part;
        this.prefix = prefix;
        if (part.document() != null) {
            reserve(START);
            reserve(END);
        }
    }

    private void reserve(String tag) {
        NodeList existing = part.document().getElementsByTagNameNS("*", tag);
        for (int i = 0; i < existing.getLength(); i++) {
            Element element = (Element) existing.item(i);
            if (tag.equals(WordMarkPart.wordName(element))) {
                String namespace = element.getNamespaceURI();
                names.add(element.getAttributeNS(namespace, "name").toLowerCase(Locale.ROOT));
                identifiers.add(element.getAttributeNS(namespace, "id"));
            }
        }
    }

    public String paragraph(int index) {
        if (index < 0) {
            return null;
        }
        return paragraphs.computeIfAbsent(index, i -> {
            Element p = part.paragraphElement(i);
            Node first = p.getFirstChild();
            while (first != null && (first.getNodeType() != Node.ELEMENT_NODE || PARAGRAPH_PROPERTIES.equals(WordMarkPart.wordName(first)))) {
                first = first.getNextSibling();
            }
            return insert(p, first, null, i);
        });
    }

    /** 已着色的文本游程以变更边界拆开，取对应游程作为精确跳转位置。@author WangYunL */
    public String at(int paragraph, int offset) {
        if (paragraph < 0 || offset < 0) {
            return paragraph(paragraph);
        }
        List<Run> list = runs.computeIfAbsent(paragraph, this::indexRuns);
        int low = 0;
        int high = list.size();
        while (low < high) {
            int middle = (low + high) >>> 1;
            if (list.get(middle).end <= offset) {
                low = middle + 1;
            } else {
                high = middle;
            }
        }
        if (low >= list.size()) {
            return paragraph(paragraph);
        }
        Run run = list.get(low);
        if (run.name == null) {
            run.name = insert((Element) run.element.getParentNode(), run.element, run.element.getNextSibling(), paragraph);
        }
        return run.name;
    }

    public boolean changed() {
        return serial != 0;
    }

    /** 原位书签保留自身段落坐标，供后续章节归属判定。@author WangYunL */
    public int position(String bookmark) {
        return positions.getOrDefault(bookmark, -1);
    }

    private List<Run> indexRuns(int index) {
        Element p = part.paragraphElement(index);
        NodeList elements = p.getElementsByTagNameNS(p.getNamespaceURI(), "r");
        List<Run> result = new ArrayList<>();
        int end = 0;
        for (int i = 0; i < elements.getLength(); i++) {
            Element run = (Element) elements.item(i);
            if (!belongsTo(run, p)) {
                continue;
            }
            int length = 0;
            for (Node node = run.getFirstChild(); node != null; node = node.getNextSibling()) {
                String text = WordMarkPart.childText(node);
                if (text != null) {
                    length += text.length();
                }
            }
            if (length != 0) {
                end += length;
                result.add(new Run(run, end));
            }
        }
        return result;
    }

    private static boolean belongsTo(Element run, Element p) {
        for (Node node = run.getParentNode(); node != null && node != p; node = node.getParentNode()) {
            String tag = WordMarkPart.wordName(node);
            if ("p".equals(tag) || "del".equals(tag) || "moveFrom".equals(tag)) {
                return false;
            }
        }
        return true;
    }

    private String insert(Element parent, Node first, Node afterLast, int paragraph) {
        String id;
        String name;
        do {
            serial++;
            id = Integer.toString(serial);
            name = prefix + Integer.toString(serial, Character.MAX_RADIX);
        } while (identifiers.contains(id) || names.contains(name.toLowerCase(Locale.ROOT)));
        String ns = parent.getNamespaceURI();
        Element start = parent.getOwnerDocument().createElementNS(ns, "w:" + START);
        start.setAttributeNS(ns, "w:id", id);
        start.setAttributeNS(ns, "w:name", name);
        Element end = parent.getOwnerDocument().createElementNS(ns, "w:" + END);
        end.setAttributeNS(ns, "w:id", id);
        parent.insertBefore(start, first);
        parent.insertBefore(end, afterLast);
        positions.put(name, paragraph);
        return name;
    }

    /** 按游程末尾坐标二分寻址，同一游程的书签只生成一次。@author WangYunL */
    private static final class Run {
        final Element element;
        final int end;
        String name;

        Run(Element element, int end) {
            this.element = element;
            this.end = end;
        }
    }
}
