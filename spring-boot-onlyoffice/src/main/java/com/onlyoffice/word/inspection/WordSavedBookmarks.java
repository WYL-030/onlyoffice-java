package com.onlyoffice.word.inspection;

import com.onlyoffice.word.xml.WordMarkPart;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** 从正文 XML 读取可唯一定位的原有书签，不修改文档结构。@author WangYunL */
final class WordSavedBookmarks {
    private static final String START = "bookmarkStart";
    private static final String END = "bookmarkEnd";
    private static final String ID = "id";
    private static final int MAX_DEPTH = 128;
    private static final Pattern NAME = Pattern.compile("[\\p{L}_][\\p{L}\\p{Nd}_]{0,39}");

    private WordSavedBookmarks() {
    }

    static boolean validName(String name) {
        return NAME.matcher(name).matches();
    }

    static List<Entry> list(Document document) {
        Map<String, Element> starts = new LinkedHashMap<>();
        Map<String, Element> ends = new HashMap<>(32);
        Set<String> ambiguous = new HashSet<>(16);
        read(document, START, starts, ambiguous);
        read(document, END, ends, ambiguous);
        Set<String> repeatedNames = repeatedNames(document);
        List<Entry> result = new ArrayList<>();
        starts.forEach((id, start) -> {
            Element end = ends.get(id);
            String name = start.getAttributeNS(start.getNamespaceURI(), "name");
            boolean paired = end != null && (start.compareDocumentPosition(end) & Node.DOCUMENT_POSITION_FOLLOWING) != 0;
            if (paired && !ambiguous.contains(id) && validName(name)) {
                String key = name.toLowerCase(Locale.ROOT);
                if (!repeatedNames.contains(key)) {
                    result.add(new Entry(name));
                }
            }
        });
        return result;
    }

    private static Set<String> repeatedNames(Document document) {
        Set<String> seen = new HashSet<>(32);
        Set<String> repeated = new HashSet<>(16);
        NodeList nodes = document.getElementsByTagNameNS("*", START);
        for (int index = 0; index < nodes.getLength(); index++) {
            Element element = (Element) nodes.item(index);
            if (START.equals(WordMarkPart.wordName(element))) {
                String name = element.getAttributeNS(element.getNamespaceURI(), "name").toLowerCase(Locale.ROOT);
                if (!seen.add(name)) {
                    repeated.add(name);
                }
            }
        }
        return repeated;
    }

    private static void read(Document document, String tag, Map<String, Element> output, Set<String> ambiguous) {
        NodeList nodes = document.getElementsByTagNameNS("*", tag);
        for (int index = 0; index < nodes.getLength(); index++) {
            Element element = (Element) nodes.item(index);
            if (tag.equals(WordMarkPart.wordName(element)) && inBody(element)) {
                String id = element.getAttributeNS(element.getNamespaceURI(), ID);
                if (!id.isEmpty() && output.putIfAbsent(id, element) != null) {
                    ambiguous.add(id);
                }
            }
        }
    }

    /** 正文表格内书签也可定位，删除修订和独立文本框里的书签排除。@author WangYunL */
    private static boolean inBody(Node element) {
        int depth = 0;
        for (Node parent = element.getParentNode(); parent instanceof Element; parent = parent.getParentNode()) {
            if (++depth > MAX_DEPTH) {
                return false;
            }
            String tag = WordMarkPart.wordName(parent);
            switch (tag) {
                case "del":
                case "moveFrom":
                case "txbxContent":
                    return false;
                case "body":
                    return true;
                default:
                    break;
            }
        }
        return false;
    }

    /** 原有书签按文档位置排序，隐藏书签仅在启用查看时显示。@author WangYunL */
    static final class Entry {
        public final String name;
        public final boolean hidden;

        private Entry(String name) {
            this.name = name;
            this.hidden = name.startsWith("_");
        }
    }
}
