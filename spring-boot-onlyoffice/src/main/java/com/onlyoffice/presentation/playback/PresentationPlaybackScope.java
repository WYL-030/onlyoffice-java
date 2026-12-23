package com.onlyoffice.presentation.playback;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.presentation.slide.PresentationLinkTargets;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

import static com.onlyoffice.presentation.slide.PresentationInspectionGeometry.child;

/** 校验放映页段并引用文稿已有的自定义放映。@author WangYunL */
final class PresentationPlaybackScope {
    private static final String ALL = "all";
    private static final String RANGE = "range";
    private static final String CUSTOM = "custom";
    private static final String SLIDE_ALL = "sldAll";
    private static final String SLIDE_RANGE = "sldRg";
    private static final String CUSTOM_SHOW = "custShow";
    private static final String CUSTOM_SHOW_LIST = "custShowLst";
    private static final String SLIDE_IDS = "sldIdLst";
    private static final String SLIDE_ID = "sldId";
    private static final String ID = "id";
    private static final String REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    private static final String STRICT_REL = "http://purl.oclc.org/ooxml/officeDocument/relationships";
    private static final Pattern SHOW_ID = Pattern.compile("[0-9]{1,10}");
    private static final long MAX_ID = 0xffffffffL;
    private static final int NAME_LIMIT = 160;
    private static final String NAME = "name";
    private static final String SLIDE_LIST = "sldLst";
    private static final String SLIDE = "sld";
    private static final Set<String> AFTER_SHOWS = new HashSet<>(Arrays.asList(
        "photoAlbum", "custDataLst", "kinsoku", "defaultTextStyle", "modifyVerifier", "extLst"));
    private final Element main;
    private final List<Element> sourceSlides;
    final int slideCount;
    final Choice current;
    final List<CustomShow> customShows;

    PresentationPlaybackScope(Element main, Element properties) {
        this.main = main;
        sourceSlides = children(child(main, SLIDE_IDS), SLIDE_ID);
        Set<String> slideIds = new HashSet<>();
        for (Element slide : sourceSlides) {
            String id = relationship(slide);
            if (!id.isEmpty()) {
                slideIds.add(id);
            }
        }
        slideCount = sourceSlides.size();
        customShows = shows(main, slideIds);
        current = choice(properties);
    }

    static Choice read(JsonNode node) {
        if (!node.isObject()) {
            throw invalid();
        }
        switch (node.path("kind").asText()) {
            case ALL:
                return new Choice(ALL, 0, 0, "");
            case RANGE:
                int start = number(node.path("start"));
                int end = number(node.path("end"));
                if (start > end) {
                    throw invalid();
                }
                return new Choice(RANGE, start, end, "");
            case CUSTOM:
                String id = node.path("id").asText("");
                if (!validId(id)) {
                    throw invalid();
                }
                return new Choice(CUSTOM, 0, 0, id);
            default:
                throw invalid();
        }
    }

    private Choice choice(Element properties) {
        Element range = child(properties, SLIDE_RANGE);
        if (range != null) {
            try {
                int start = Integer.parseInt(range.getAttribute("st"));
                int end = Integer.parseInt(range.getAttribute("end"));
                if (start > 0 && start <= end && end <= slideCount) {
                    return new Choice(RANGE, start, end, "");
                }
            } catch (NumberFormatException ignored) {
                // 异常保存的页段交由用户重新选择。@author WangYunL
            }
            return new Choice("unknown", 0, 0, "");
        }
        Element custom = child(properties, CUSTOM_SHOW);
        if (custom != null) {
            String id = custom.getAttribute(ID);
            return exists(id) ? new Choice(CUSTOM, 0, 0, id) : new Choice("unknown", 0, 0, "");
        }
        return new Choice(ALL, 0, 0, "");
    }

    private static List<CustomShow> shows(Element main, Set<String> slideIds) {
        Map<String, CustomShow> unique = new LinkedHashMap<>(16);
        Set<String> repeated = new HashSet<>();
        for (Element show : children(child(main, CUSTOM_SHOW_LIST), CUSTOM_SHOW)) {
            String id = show.getAttribute(ID);
            if (!validId(id)) {
                continue;
            }
            List<Element> pages = children(child(show, SLIDE_LIST), SLIDE);
            boolean usable = !pages.isEmpty() && pages.stream().allMatch(page -> slideIds.contains(relationship(page)));
            String name = PresentationLinkTargets.excerpt(show.getAttribute(NAME), NAME_LIMIT);
            if (unique.containsKey(id)) {
                repeated.add(id);
            }
            unique.put(id, usable ? new CustomShow(id, name, pages.size()) : null);
        }
        repeated.forEach(unique::remove);
        unique.values().removeIf(Objects::isNull);
        return new ArrayList<>(unique.values());
    }

    private static List<Element> children(Element parent, String name) {
        List<Element> values = new ArrayList<>();
        for (Node node = parent == null ? null : parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element && name.equals(node.getLocalName()) && Objects.equals(parent.getNamespaceURI(), node.getNamespaceURI())) {
                values.add((Element) node);
            }
        }
        return values;
    }

    private static String relationship(Element item) {
        String id = item.getAttributeNS(REL, ID);
        return id.isEmpty() ? item.getAttributeNS(STRICT_REL, ID) : id;
    }

    private boolean exists(String id) {
        return customShows.stream().anyMatch(show -> show.id.equals(id));
    }

    String slideRelationship(int page) {
        if (page > slideCount || page < 1) {
            throw PresentationCustomSequence.invalid("自定义放映顺序超出原稿页数");
        }
        return relationship(sourceSlides.get(page - 1));
    }

    /** 新增命名放映，保留原有定义及幻灯片关系。@author WangYunL */
    Choice add(PresentationCustomSequence sequence, boolean strict) {
        Element showList = child(main, CUSTOM_SHOW_LIST);
        Set<Long> ids = new HashSet<>();
        for (Element show : children(showList, CUSTOM_SHOW)) {
            if (sequence.name.equalsIgnoreCase(show.getAttribute(NAME).trim())) {
                throw PresentationCustomSequence.invalid("已有同名自定义放映，请使用其它名称");
            }
            String id = show.getAttribute(ID);
            if (validId(id)) {
                ids.add(Long.parseLong(id));
            }
        }
        long number = 0;
        while (ids.contains(number)) {
            number++;
        }
        String id = Long.toString(number);
        if (showList == null) {
            showList = element(CUSTOM_SHOW_LIST);
            main.insertBefore(showList, afterShows());
        }
        Element show = element(CUSTOM_SHOW);
        show.setAttribute(NAME, sequence.name);
        show.setAttribute(ID, id);
        Element pages = element(SLIDE_LIST);
        for (Integer page : sequence.pages) {
            Element item = element(SLIDE);
            item.setAttributeNS(strict ? STRICT_REL : REL, "r:" + ID, slideRelationship(page));
            pages.appendChild(item);
        }
        show.appendChild(pages);
        showList.appendChild(show);
        customShows.add(new CustomShow(id, sequence.name, sequence.pages.size()));
        return new Choice(CUSTOM, 0, 0, id);
    }

    Document getMainDocument() {
        return main.getOwnerDocument();
    }

    boolean matches(Choice scope, PresentationCustomSequence expected) {
        if (!current.same(scope)) {
            return false;
        }
        if (expected == null) {
            return true;
        }
        for (Element show : children(child(main, CUSTOM_SHOW_LIST), CUSTOM_SHOW)) {
            if (scope.id.equals(show.getAttribute(ID)) && expected.name.equals(show.getAttribute(NAME))) {
                List<String> stored = new ArrayList<>(expected.pages.size());
                for (Element slide : children(child(show, SLIDE_LIST), SLIDE)) {
                    stored.add(relationship(slide));
                }
                List<String> requested = new ArrayList<>(expected.pages.size());
                for (Integer page : expected.pages) {
                    requested.add(slideRelationship(page));
                }
                return stored.equals(requested);
            }
        }
        return false;
    }

    private Element element(String name) {
        return main.getOwnerDocument().createElementNS(main.getNamespaceURI(), "p:" + name);
    }

    private Node afterShows() {
        for (Node node = main.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (Objects.equals(main.getNamespaceURI(), node.getNamespaceURI()) && AFTER_SHOWS.contains(node.getLocalName())) {
                return node;
            }
        }
        return null;
    }

    /** 仅替换互斥的放映选择元素，放映模式、笔颜色及扩展保留。@author WangYunL */
    void apply(Element settings, Choice requested) {
        boolean outside = RANGE.equals(requested.kind) && requested.end > slideCount;
        boolean undefined = CUSTOM.equals(requested.kind) && !exists(requested.id);
        if (slideCount == 0 || outside || undefined) {
            throw invalid();
        }
        for (String name : new String[] {SLIDE_ALL, SLIDE_RANGE, CUSTOM_SHOW}) {
            for (Element item : children(settings, name)) {
                settings.removeChild(item);
            }
        }
        String namespace = settings.getNamespaceURI();
        Element choice;
        if (RANGE.equals(requested.kind)) {
            choice = settings.getOwnerDocument().createElementNS(namespace, "p:" + SLIDE_RANGE);
            choice.setAttribute("st", Integer.toString(requested.start));
            choice.setAttribute("end", Integer.toString(requested.end));
        } else if (CUSTOM.equals(requested.kind)) {
            choice = settings.getOwnerDocument().createElementNS(namespace, "p:" + CUSTOM_SHOW);
            choice.setAttribute(ID, requested.id);
        } else {
            choice = settings.getOwnerDocument().createElementNS(namespace, "p:" + SLIDE_ALL);
        }
        Element pen = child(settings, "penClr");
        settings.insertBefore(choice, pen == null ? child(settings, "extLst") : pen);
    }

    private static boolean validId(String id) {
        return SHOW_ID.matcher(id).matches() && Long.parseLong(id) <= MAX_ID;
    }

    private static int number(JsonNode node) {
        if (!node.isIntegralNumber() || !node.canConvertToInt() || node.intValue() < 1) {
            throw invalid();
        }
        return node.intValue();
    }

    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择有效的放映页段或演示文稿中已有的自定义放映");
    }

    /** 放映范围用物理页号或已有自定义放映标识表达。@author WangYunL */
    static final class Choice {
        public final String kind;
        public final int start;
        public final int end;
        public final String id;

        private Choice(String kind, int start, int end, String id) {
            this.kind = kind;
            this.start = start;
            this.end = end;
            this.id = id;
        }

        boolean same(Choice other) {
            return kind.equals(other.kind) && start == other.start && end == other.end && id.equals(other.id);
        }
    }

    /** 已有自定义放映由名称和放映位置数量区分。@author WangYunL */
    static final class CustomShow {
        public final String id;
        public final String name;
        public final int positions;

        private CustomShow(String id, String name, int positions) {
            this.id = id;
            this.name = name;
            this.positions = positions;
        }
    }
}
