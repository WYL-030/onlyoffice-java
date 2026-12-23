package com.onlyoffice.presentation.slide;

import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/** 读取 DrawingML 保存的字体声明及主题别名，空字体槽由清单标为待核对。@author WangYunL */
final class PresentationFontDeclarations {
    private static final String DRAWING = "http://schemas.openxmlformats.org/drawingml/2006/main";
    private static final String STRICT = "http://purl.oclc.org/ooxml/drawingml/main";
    private static final int MAX_DEPTH = 128;
    private static final int MAX_NAME = 180;
    private static final String LATIN = "latin";
    private static final String EAST_ASIA = "ea";
    private static final String COMPLEX = "cs";

    private PresentationFontDeclarations() {
    }

    static Set<String> fonts(Node root) {
        Set<String> candidates = new LinkedHashSet<>();
        scan(root, candidates, 0);
        return candidates;
    }

    private static void scan(Node root, Set<String> result, int depth) {
        if (depth > MAX_DEPTH) {
            throw PresentationSlideMap.limit("演示文稿的字体声明结构层级过多");
        }
        if (root instanceof Element && drawing(root) && fontSlot(root.getLocalName())) {
            String name = typeface((Element) root);
            if (!name.isEmpty()) {
                result.add(name);
            }
        }
        for (Node node = root == null ? null : root.getFirstChild(); node != null; node = node.getNextSibling()) {
            scan(node, result, depth + 1);
        }
    }

    static Map<String, String> theme(Node root) {
        Map<String, String> result = new HashMap<>(8);
        Element scheme = child(child(root, "themeElements"), "fontScheme");
        addTheme(result, child(scheme, "majorFont"), "+mj");
        addTheme(result, child(scheme, "minorFont"), "+mn");
        return result;
    }

    private static void addTheme(Map<String, String> theme, Element group, String prefix) {
        theme.put(prefix + "-lt", typeface(child(group, LATIN)));
        theme.put(prefix + "-ea", typeface(child(group, EAST_ASIA)));
        theme.put(prefix + "-cs", typeface(child(group, COMPLEX)));
    }

    static boolean alias(String name) {
        return name.startsWith("+mj-") || name.startsWith("+mn-");
    }

    private static Element child(Node root, String name) {
        for (Node node = root == null ? null : root.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (name.equals(node.getLocalName()) && drawing(node)) {
                return (Element) node;
            }
        }
        return null;
    }

    private static boolean drawing(Node node) {
        return DRAWING.equals(node.getNamespaceURI()) || STRICT.equals(node.getNamespaceURI());
    }

    private static boolean fontSlot(String name) {
        return LATIN.equals(name) || EAST_ASIA.equals(name) || COMPLEX.equals(name) || "sym".equals(name);
    }

    static String typeface(Element element) {
        String name = element == null ? "" : element.getAttribute("typeface").trim();
        return name.codePointCount(0, name.length()) > MAX_NAME
            ? name.substring(0, name.offsetByCodePoints(0, MAX_NAME)) + "…" : name;
    }
}
