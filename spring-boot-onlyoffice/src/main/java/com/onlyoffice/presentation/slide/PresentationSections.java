package com.onlyoffice.presentation.slide;

import com.onlyoffice.document.storage.DocumentDigest;

import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import static com.onlyoffice.presentation.slide.PresentationInspectionGeometry.child;

/** 读取 PPTX 章节扩展，按演示文稿真实页序解析成员。@author WangYunL */
final class PresentationSections {
    private static final String P14 = "http://schemas.microsoft.com/office/powerpoint/2010/main";
    private static final String ID = "id";
    private static final String SLIDE_LIST = "sldIdLst";
    private static final int MAX_SECTIONS = 160;
    private static final Pattern GUID = Pattern.compile("[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}");

    private PresentationSections() {
    }

    /** 返回空清单表示没有章节，返回空值表示章节扩展无法完整解析。@author WangYunL */
    static List<Section> read(XMLSlideShow show) {
        Node root = show.getCTPresentation().getDomNode();
        Element definitions = findSections(root);
        if (definitions == null) {
            return Collections.emptyList();
        }
        Map<String, Integer> pageIds = pageIds(child(root, SLIDE_LIST));
        Set<Integer> seen = new HashSet<>(16);
        List<Section> sections = new ArrayList<>();
        for (Node node = definitions.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (isSectionNode(node, "section")) {
                if (sections.size() >= MAX_SECTIONS) {
                    return null;
                }
                Element section = (Element) node;
                List<Integer> pages = members(child(section, SLIDE_LIST), pageIds, seen);
                if (pages == null) {
                    return null;
                }
                sections.add(new Section(identity(section.getAttribute(ID)), section.getAttribute("name"), pages));
            }
        }
        return sections;
    }

    private static Element findSections(Node root) {
        Element list = child(root, "extLst");
        for (Node extension = list == null ? null : list.getFirstChild(); extension != null; extension = extension.getNextSibling()) {
            Element entry = child(extension, "sectionLst");
            if (entry != null && P14.equals(entry.getNamespaceURI())) {
                return entry;
            }
        }
        return null;
    }

    private static Map<String, Integer> pageIds(Element list) {
        Map<String, Integer> pages = new HashMap<>(16);
        int number = 0;
        for (Node node = list == null ? null : list.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element && "sldId".equals(node.getLocalName())) {
                pages.put(((Element) node).getAttribute(ID), ++number);
            }
        }
        return pages;
    }

    private static List<Integer> members(Element list, Map<String, Integer> pageIds, Set<Integer> seen) {
        if (list == null || !P14.equals(list.getNamespaceURI())) {
            return null;
        }
        List<Integer> pages = new ArrayList<>();
        for (Node node = list.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (isSectionNode(node, "sldId")) {
                Integer page = pageIds.get(((Element) node).getAttribute(ID));
                if (page == null || !seen.add(page)) {
                    return null;
                }
                pages.add(page);
            }
        }
        return pages;
    }

    private static boolean isSectionNode(Node node, String name) {
        return node instanceof Element && name.equals(node.getLocalName()) && P14.equals(node.getNamespaceURI());
    }

    private static String identity(String value) {
        String token = value.startsWith("{") && value.endsWith("}") ? value.substring(1, value.length() - 1) : value;
        return GUID.matcher(token).matches() ? token.toLowerCase(Locale.ROOT) : "";
    }

    /** 对照只使用有效内部身份、展示名和解析后的页序。@author WangYunL */
    static final class Section {
        public final String id;
        public final String name;
        public final String nameKey;
        public final List<Integer> pages;

        Section(String id, String name, List<Integer> pages) {
            this.id = id;
            this.name = PresentationLinkTargets.excerpt(name, 240);
            nameKey = DocumentDigest.sha256(name);
            this.pages = pages;
        }
    }
}
