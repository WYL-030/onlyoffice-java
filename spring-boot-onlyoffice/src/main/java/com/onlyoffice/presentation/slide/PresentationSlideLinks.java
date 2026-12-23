package com.onlyoffice.presentation.slide;

import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** 读取幻灯片中保存的图形和文字链接，关联到原始对象位置和触发方式。@author WangYunL */
final class PresentationSlideLinks {
    private static final String DRAWING = "http://schemas.openxmlformats.org/drawingml/2006/main";
    private static final String STRICT_DRAWING = "http://purl.oclc.org/ooxml/drawingml/main";
    private static final String PRESENTATION = "http://schemas.openxmlformats.org/presentationml/2006/main";
    private static final String STRICT_PRESENTATION = "http://purl.oclc.org/ooxml/presentationml/main";
    private static final String GROUP = "grpSp";
    private static final String CLICK = "click";
    private static final String HOVER = "hover";
    private static final String PARAGRAPH = "p";
    private static final String RUN = "r";
    private static final String FIELD = "fld";
    private static final String CLICK_LINK = "hlinkClick";
    private static final String HOVER_LINK = "hlinkMouseOver";
    private static final String FALLBACK_HOVER = "hlinkHover";
    private static final int MAX_LINKS = 100;
    private static final int LABEL_LIMIT = 180;
    private static final int MAX_DEPTH = 128;
    private final XSLFSlide slide;
    private final PresentationLinkTargets targets;
    private final Consumer<Link> finding;
    private final List<Link> links = new ArrayList<>();
    private int count;

    PresentationSlideLinks(XSLFSlide slide, PresentationLinkTargets targets, Consumer<Link> finding) {
        this.slide = slide;
        this.targets = targets;
        this.finding = finding;
    }

    static Sheet read(XSLFSlide slide, PresentationLinkTargets targets) {
        PresentationSlideLinks reader = new PresentationSlideLinks(slide, targets, null);
        Node xml = slide.getXmlObject().getDomNode();
        Element tree = child(child(xml, "cSld"), "spTree");
        reader.shapes(tree, "", 0);
        return new Sheet(reader.links, reader.count);
    }

    private void shapes(Node parent, String path, int depth) {
        if (depth > MAX_DEPTH) {
            throw PresentationSlideMap.limit("幻灯片图形嵌套层级过多");
        }
        int index = 0;
        for (Node node = parent == null ? null : parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (isShape(node)) {
                Element shape = (Element) node;
                String position = path + "/" + ++index;
                readShape(shape, position, depth);
            }
        }
    }

    private void readShape(Element shape, String position, int depth) {
        inspectShapeLinks(shape, position, depth);
        if (GROUP.equals(shape.getLocalName())) {
            shapes(shape, position, depth + 1);
        }
    }

    /** 检查页复用当前对象的链接读取，组合子对象仍由调用者遍历。@author WangYunL */
    void inspectShapeLinks(Element shape, String position, int depth) {
        Element description = description(shape);
        String name = description == null ? "" : description.getAttribute("name");
        String kind = shape.getLocalName();
        String owner = limited(name.isEmpty() ? fallback(kind) : name);
        objectLink(description, owner, kind, position, CLICK);
        objectLink(description, owner, kind, position, HOVER);
        if (!GROUP.equals(kind)) {
            paragraphs(shape, owner, kind, position, new int[1], depth + 1);
        }
    }

    private void objectLink(Element properties, String owner, String kind, String position, String trigger) {
        Element raw = link(properties, trigger);
        if (raw != null) {
            append("object", owner, kind, position, trigger, owner, targets.read(slide.getPackagePart(), raw));
        }
    }

    private void paragraphs(Node node, String owner, String kind, String position, int[] order, int depth) {
        if (depth > MAX_DEPTH) {
            throw PresentationSlideMap.limit("幻灯片图形嵌套层级过多");
        }
        if (drawing(node, PARAGRAPH)) {
            String paragraph = position + "/p" + ++order[0];
            inlineLinks(node, owner, kind, paragraph, CLICK);
            inlineLinks(node, owner, kind, paragraph, HOVER);
            return;
        }
        for (Node child = node.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child.getNodeType() == Node.ELEMENT_NODE) {
                paragraphs(child, owner, kind, position, order, depth + 1);
            }
        }
    }

    private void inlineLinks(Node paragraph, String owner, String kind, String position, String trigger) {
        Span span = new Span();
        for (Node run = paragraph.getFirstChild(); run != null; run = run.getNextSibling()) {
            if (drawing(run, RUN) || drawing(run, FIELD)) {
                String value = runText(child(run, "t"));
                Element raw = link(child(run, "rPr"), trigger);
                PresentationLinkTargets.Target next = raw == null ? null : targets.read(slide.getPackagePart(), raw);
                if (next == null || span.target == null || !span.target.same(next)) {
                    publishSpan(span, owner, kind, position, trigger);
                    span.start = span.offset;
                    span.target = next;
                }
                if (span.target != null) {
                    span.text.append(value);
                }
                span.offset += value.length();
            } else if (drawing(run, "br")) {
                publishSpan(span, owner, kind, position, trigger);
                span.offset++;
            }
        }
        publishSpan(span, owner, kind, position, trigger);
    }

    /** 通过 XMLBeans 支持的文本节点读取原始游程，保留空格。@author WangYunL */
    private static String runText(Element text) {
        StringBuilder value = new StringBuilder();
        for (Node node = text == null ? null : text.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node.getNodeType() == Node.TEXT_NODE || node.getNodeType() == Node.CDATA_SECTION_NODE) {
                value.append(node.getNodeValue());
            }
        }
        return value.toString();
    }

    /** 同一个文字链接跨越字号或样式游程时合并为一条。@author WangYunL */
    private void publishSpan(Span span, String owner, String kind, String position, String trigger) {
        if (span.target != null && span.text.length() > 0) {
            String label = limited(span.text.toString());
            append("text", owner, kind, position + ":" + span.start, trigger, label, span.target);
        }
        span.text.setLength(0);
        span.target = null;
    }

    private void append(String carrier, String owner, String kind, String position, String trigger, String label,
                        PresentationLinkTargets.Target target) {
        count++;
        if (finding != null) {
            finding.accept(new Link(carrier, owner, kind, position, trigger, label, target));
        } else if (links.size() < MAX_LINKS) {
            links.add(new Link(carrier, owner, kind, position, trigger, label, target));
        }
    }

    private static String limited(String value) {
        return PresentationLinkTargets.excerpt(value, LABEL_LIMIT);
    }

    private static String fallback(String kind) {
        switch (kind) {
            case "pic": return "图片";
            case GROUP: return "组合图形";
            case "graphicFrame": return "图形框";
            default: return "形状";
        }
    }

    private static boolean isShape(Node node) {
        String namespace = node.getNamespaceURI();
        boolean shapeNamespace = PRESENTATION.equals(namespace) || STRICT_PRESENTATION.equals(namespace);
        if (node.getNodeType() != Node.ELEMENT_NODE || !shapeNamespace) {
            return false;
        }
        switch (node.getLocalName()) {
            case "sp":
            case GROUP:
            case "pic":
            case "graphicFrame":
            case "cxnSp":
                return true;
            default:
                return false;
        }
    }

    private static Element description(Element owner) {
        for (Node node = owner.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node.getNodeType() == Node.ELEMENT_NODE && node.getLocalName().startsWith("nv")) {
                Element properties = child(node, "cNvPr");
                if (properties != null) {
                    return properties;
                }
            }
        }
        return null;
    }

    private static Element link(Element owner, String trigger) {
        Element hyperlink = child(owner, CLICK.equals(trigger) ? CLICK_LINK : HOVER_LINK);
        return hyperlink == null && HOVER.equals(trigger) ? child(owner, FALLBACK_HOVER) : hyperlink;
    }

    private static Element child(Node element, String local) {
        for (Node node = element == null ? null : element.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node.getNodeType() == Node.ELEMENT_NODE && local.equals(node.getLocalName())) {
                return (Element) node;
            }
        }
        return null;
    }

    private static boolean drawing(Node node, String local) {
        String namespace = node.getNamespaceURI();
        return local.equals(node.getLocalName()) && (DRAWING.equals(namespace) || STRICT_DRAWING.equals(namespace));
    }

    /** 超出显示上限时一并返回实际总数，浏览器能提示未展示范围。@author WangYunL */
    static final class Sheet {
        public final List<Link> links;
        public final int count;

        Sheet(List<Link> links, int count) {
            this.links = links;
            this.count = count;
        }
    }

    /** 链接文本和宿主名称只用于清单显示和两侧配对。@author WangYunL */
    static final class Link {
        public final String carrier;
        public final String owner;
        public final String objectKind;
        public final String position;
        public final String trigger;
        public final String label;
        public final PresentationLinkTargets.Target target;

        Link(String carrier, String owner, String objectKind, String position, String trigger, String label,
             PresentationLinkTargets.Target target) {
            this.carrier = carrier;
            this.owner = owner;
            this.objectKind = objectKind;
            this.position = position;
            this.trigger = trigger;
            this.label = label;
            this.target = target;
        }
    }

    /** 同一段内按可见文字偏移记录链接。@author WangYunL */
    private static final class Span {
        int offset;
        int start;
        final StringBuilder text = new StringBuilder();
        PresentationLinkTargets.Target target;
    }
}
