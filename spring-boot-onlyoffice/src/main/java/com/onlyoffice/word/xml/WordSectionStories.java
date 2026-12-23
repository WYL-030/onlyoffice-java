package com.onlyoffice.word.xml;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.onlyoffice.word.comparison.MarkedDocxPair;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** 按节和首页/偶数页/默认页角色配对页眉页脚，各自的关系编号和部件名称可以不同。@author WangYunL */
public final class WordSectionStories {
    public static final String RELS = "word/_rels/document.xml.rels";
    private static final String REFERENCE = "Reference";
    private static final String HEADER_REFERENCE = "headerReference";
    private static final String FOOTER_REFERENCE = "footerReference";
    private static final String SECTION = "sectPr";
    private static final String DEFAULT = "default";
    private static final List<String> PAGE_TYPES = Arrays.asList("", DEFAULT, "first", "even");
    private static final int ROLE_CAPACITY = 8;
    public static final int MAX_SECTIONS = 2000;
    private static final String BODY = "body";
    private static final String PARAGRAPH_PROPERTIES = "pPr";
    private static final String EXTERNAL = "External";
    private static final String REL_NS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    private static final String STRICT_REL_NS = "http://purl.oclc.org/ooxml/officeDocument/relationships";
    private static final URI BASE = URI.create("/word/document.xml");
    private static final Pattern STORY_PATH = Pattern.compile("/word/(?:header|footer)[0-9]+\\.xml");

    private WordSectionStories() {
    }

    public static Map<String, String> slots(Document body, Document relations) {
        Map<String, String> result = new LinkedHashMap<>();
        if (relations == null || body == null) {
            return result;
        }
        Map<String, String> targets = targets(relations);
        Map<String, String> inherited = new HashMap<>(ROLE_CAPACITY);
        String ns = body.getDocumentElement().getNamespaceURI();
        NodeList sections = body.getElementsByTagNameNS(ns, SECTION);
        int sectionIndex = 0;
        int sectionCount = sections.getLength();
        if (sectionCount > MAX_SECTIONS) {
            throw MarkedDocxPair.tooLarge();
        }
        for (int i = 0; i < sectionCount; i++) {
            Node section = sections.item(i);
            String parent = WordMarkPart.wordName(section.getParentNode());
            if (BODY.equals(parent) || PARAGRAPH_PROPERTIES.equals(parent)) {
                updateReferences(section, targets, inherited);
                for (Map.Entry<String, String> slot : inherited.entrySet()) {
                    result.put(sectionIndex + ":" + slot.getKey(), slot.getValue());
                }
                sectionIndex++;
            }
        }
        return result;
    }

    private static Map<String, String> targets(Document relations) {
        Map<String, String> targets = new HashMap<>(ROLE_CAPACITY);
        for (Node node = relations.getDocumentElement().getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node.getNodeType() != Node.ELEMENT_NODE) {
                continue;
            }
            Element relation = (Element) node;
            String type = relation.getAttribute("Type");
            if (EXTERNAL.equals(relation.getAttribute("TargetMode")) || !isStory(type)) {
                continue;
            }
            try {
                URI path = BASE.resolve(relation.getAttribute("Target")).normalize();
                String name = path.getPath();
                boolean internal = !path.isAbsolute() && path.getAuthority() == null;
                boolean recognized = name != null && STORY_PATH.matcher(name).matches();
                if (internal && recognized) {
                    targets.put(relation.getAttribute("Id"), name.substring(1));
                }
            } catch (IllegalArgumentException ignored) {
                // 其他无效或不可识别的关系保持在源包中。@author WangYunL
            }
        }
        return targets;
    }

    private static boolean isStory(String type) {
        return type.endsWith("/header") || type.endsWith("/footer");
    }

    private static void updateReferences(Node section, Map<String, String> targets, Map<String, String> inherited) {
        for (Node child = section.getFirstChild(); child != null; child = child.getNextSibling()) {
            String name = WordMarkPart.wordName(child);
            if (!HEADER_REFERENCE.equals(name) && !FOOTER_REFERENCE.equals(name)) {
                continue;
            }
            Element reference = (Element) child;
            String id = reference.getAttributeNS(REL_NS, "id");
            if (id.isEmpty()) {
                id = reference.getAttributeNS(STRICT_REL_NS, "id");
            }
            String role = reference.getAttributeNS(reference.getNamespaceURI(), "type");
            if (!PAGE_TYPES.contains(role)) {
                continue;
            }
            String key = name.substring(0, name.length() - REFERENCE.length()) + ":" + (role.isEmpty() ? DEFAULT : role);
            String path = targets.get(id);
            if (path == null) {
                inherited.remove(key);
            } else {
                inherited.put(key, path);
            }
        }
    }

    /** 同一部件可被多节复用。出现一对多关系时保留原件，不把某一节的修改误涂到其他节。@author WangYunL */
    public static List<Pair> pairs(Map<String, String> left, Map<String, String> right) {
        Map<String, Set<String>> forward = links(left, right);
        Map<String, Set<String>> reverse = links(right, left);
        List<Pair> result = new ArrayList<>();
        for (String name : new LinkedHashSet<>(left.values())) {
            Set<String> matches = forward.get(name);
            if (matches == null) {
                result.add(new Pair(name, null));
            } else if (matches.size() == 1) {
                String target = matches.iterator().next();
                if (reverse.get(target).size() == 1) {
                    result.add(new Pair(name, target));
                }
            }
        }
        for (String name : new LinkedHashSet<>(right.values())) {
            if (!reverse.containsKey(name)) {
                result.add(new Pair(null, name));
            }
        }
        return result;
    }

    private static Map<String, Set<String>> links(Map<String, String> from, Map<String, String> to) {
        Map<String, Set<String>> links = new HashMap<>(from.size());
        for (Map.Entry<String, String> slot : from.entrySet()) {
            String target = to.get(slot.getKey());
            if (target != null) {
                links.computeIfAbsent(slot.getValue(), key -> new HashSet<>()).add(target);
            }
        }
        return links;
    }

    /** 左右各使用自己的部件路径，缺失的一侧为 null。@author WangYunL */
    public static final class Pair {
        /** 原稿的分节内容，仅供内部处理，不写入 JSON。@author WangYunL 2026-12-23 */
        @JsonIgnore
        public final String original;
        @JsonIgnore
        public final String revised;

        Pair(String original, String revised) {
            this.original = original;
            this.revised = revised;
        }
    }
}
