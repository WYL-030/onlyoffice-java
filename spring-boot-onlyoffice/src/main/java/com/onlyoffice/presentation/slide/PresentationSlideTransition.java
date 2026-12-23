package com.onlyoffice.presentation.slide;

import com.onlyoffice.document.storage.DocumentDigest;

import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;

import java.util.Map;
import java.util.Objects;
import java.util.StringJoiner;
import java.util.TreeMap;

/** 读取源幻灯片显式保存的切换和换片配置。@author WangYunL */
public final class PresentationSlideTransition {
    private static final String MARKUP = "http://schemas.openxmlformats.org/markup-compatibility/2006";
    private static final String OFFICE_2010 = "http://schemas.microsoft.com/office/powerpoint/2010/main";
    private static final String TRANSITION = "transition";
    private static final int MAX_PARAMETER_TEXT = 240;
    private static final long MAX_MILLIS = 0xffffffffL;

    public final String effect;
    public final String parameters;
    public final String parametersHash;
    public final String speed;
    public final Long duration;
    public final boolean onClick;
    public final Long advanceAfter;

    private PresentationSlideTransition(Element transition, Element effect) {
        this.effect = effect == null ? "" : effect.getLocalName();
        String settings = effect == null ? "" : parameters(effect);
        parameters = settings.length() > MAX_PARAMETER_TEXT ? settings.substring(0, MAX_PARAMETER_TEXT) : settings;
        parametersHash = DocumentDigest.sha256(settings);
        duration = effect == null ? null : millis(transition.getAttributeNS(OFFICE_2010, "dur"));
        speed = effect == null || duration != null ? "" : speed(transition.getAttribute("spd"));
        String click = transition == null ? "" : transition.getAttribute("advClick").trim();
        onClick = !"0".equals(click) && !"false".equals(click);
        advanceAfter = transition == null ? null : millis(transition.getAttribute("advTm"));
    }

    public static PresentationSlideTransition read(XSLFSlide slide) {
        Node source = slide.getXmlObject().getDomNode();
        Element transition = transition(source);
        return new PresentationSlideTransition(transition, effect(transition));
    }

    /** 标准切换优先使用直接声明，兼容性包装中使用首个切换选项或其回退。@author WangYunL */
    private static Element transition(Node slide) {
        String presentation = slide.getNamespaceURI();
        Element direct = child(slide, presentation, TRANSITION);
        if (direct != null) {
            return direct;
        }
        for (Node item = slide.getFirstChild(); item != null; item = item.getNextSibling()) {
            if (MARKUP.equals(item.getNamespaceURI()) && "AlternateContent".equals(item.getLocalName())) {
                for (Node choice = item.getFirstChild(); choice != null; choice = choice.getNextSibling()) {
                    Element value = child(choice, presentation, TRANSITION);
                    if (value != null) {
                        return value;
                    }
                }
            }
        }
        return null;
    }

    private static Element child(Node parent, String namespace, String label) {
        for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (label.equals(node.getLocalName()) && Objects.equals(namespace, node.getNamespaceURI())) {
                return (Element) node;
            }
        }
        return null;
    }

    private static Element effect(Element transition) {
        if (transition == null) {
            return null;
        }
        for (Node node = transition.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element && !"sndAc".equals(node.getLocalName()) && !"extLst".equals(node.getLocalName())) {
                return (Element) node;
            }
        }
        return null;
    }

    private static String parameters(Element effect) {
        NamedNodeMap source = effect.getAttributes();
        Map<String, String> attributes = new TreeMap<>();
        for (int i = 0; i < source.getLength(); i++) {
            Node attr = source.item(i);
            if (attr.getNamespaceURI() == null) {
                attributes.put(attr.getNodeName(), attr.getNodeValue());
            }
        }
        StringJoiner text = new StringJoiner(" · ");
        attributes.forEach((key, value) -> text.add(key + "=" + value));
        return text.toString();
    }

    private static String speed(String raw) {
        return "slow".equals(raw) || "med".equals(raw) ? raw : "fast";
    }

    private static Long millis(String raw) {
        try {
            long value = Long.parseLong(raw.trim());
            return value >= 0 && value <= MAX_MILLIS ? value : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }
}
