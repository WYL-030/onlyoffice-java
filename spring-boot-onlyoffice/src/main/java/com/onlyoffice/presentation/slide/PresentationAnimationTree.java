package com.onlyoffice.presentation.slide;

import com.onlyoffice.document.storage.DocumentDigest;

import org.apache.poi.xslf.usermodel.XSLFGroupShape;
import org.apache.poi.xslf.usermodel.XSLFShape;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/** 对动画树进行有界读取，保留时间线顺序并消除文档内部 ID 差异。@author WangYunL */
final class PresentationAnimationTree {
    private static final int MAX_NODES = 6000;
    private static final int MAX_DEPTH = 64;
    private static final int MAX_TEXT = 256 * 1024;
    static final String COMMON_TIME = "cTn";
    static final String PRESET_ID = "presetID";
    static final String PRESET_CLASS = "presetClass";
    private static final String SHAPE_ID = "spid";
    private static final String GROUP_ID = "grpId";
    private static final String ID = "id";
    private static final String TIME_REFERENCE = "tn";
    private static final String VALUE = "val";
    private static final String XMLNS = "http://www.w3.org/2000/xmlns/";
    private final List<Element> effects = new ArrayList<>();
    private final Map<String, Integer> timingIds = new HashMap<>(16);
    private final Map<String, Integer> groupIds = new HashMap<>(16);
    private final Map<String, Shape> shapes = new HashMap<>(16);
    private final Map<String, Integer> names = new HashMap<>(16);
    private final StringBuilder data = new StringBuilder();
    private int inspected;

    String read(Element root, XSLFSlide slide) {
        if (!index(root, 0) || !indexShapes(slide.getShapes(), "", 0) || !append(root)) {
            return null;
        }
        return DocumentDigest.sha256(data.toString());
    }

    List<Element> effects() {
        return effects;
    }

    String shapeLabel(String id) {
        Shape shape = shapes.get(id);
        return shape == null ? "" : shape.name.isEmpty() ? "对象 " + shape.path : shape.name;
    }

    private boolean index(Element element, int depth) {
        if (++inspected > MAX_NODES || depth > MAX_DEPTH) {
            return false;
        }
        if (COMMON_TIME.equals(element.getLocalName())) {
            String id = element.getAttribute(ID);
            if (!id.isEmpty()) {
                timingIds.putIfAbsent(id, timingIds.size() + 1);
            }
            if (element.hasAttribute(PRESET_ID) || element.hasAttribute(PRESET_CLASS)) {
                effects.add(element);
            }
        }
        if (element.hasAttribute(GROUP_ID)) {
            String id = element.getAttribute(GROUP_ID);
            groupIds.putIfAbsent(id, groupIds.size() + 1);
        }
        for (Node node = element.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element && !index((Element) node, depth + 1)) {
                return false;
            }
        }
        return true;
    }

    private boolean indexShapes(List<XSLFShape> items, String parent, int depth) {
        if (depth > MAX_DEPTH) {
            return false;
        }
        int index = 0;
        for (XSLFShape item : items) {
            if (++inspected > MAX_NODES) {
                return false;
            }
            String path = parent + ++index;
            String name = Objects.toString(item.getShapeName(), "");
            shapes.put(Integer.toString(item.getShapeId()), new Shape(name, path));
            names.merge(name, 1, Integer::sum);
            if (item instanceof XSLFGroupShape && !indexShapes(((XSLFGroupShape) item).getShapes(), path + ".", depth + 1)) {
                return false;
            }
        }
        return true;
    }

    private boolean append(Element element) {
        token(element.getNamespaceURI());
        String local = element.getLocalName();
        token(local);
        NamedNodeMap attributes = element.getAttributes();
        Map<String, String> sorted = new TreeMap<>();
        for (int index = 0; index < attributes.getLength(); index++) {
            Node attribute = attributes.item(index);
            if (!XMLNS.equals(attribute.getNamespaceURI())) {
                sorted.put(Objects.toString(attribute.getNamespaceURI(), "") + " " + attribute.getLocalName(),
                    normalized(local, attribute.getLocalName(), attribute.getNodeValue()));
            }
        }
        sorted.forEach((key, value) -> { token(key); token(value); });
        data.append(';');
        for (Node node = element.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element) {
                if (!append((Element) node)) {
                    return false;
                }
            } else if (node.getNodeType() == Node.TEXT_NODE || node.getNodeType() == Node.CDATA_SECTION_NODE) {
                String text = node.getNodeValue();
                if (!text.trim().isEmpty()) {
                    token(text);
                }
            }
        }
        data.append('!');
        return data.length() <= MAX_TEXT;
    }

    private String normalized(String node, String key, String value) {
        if (SHAPE_ID.equals(key)) {
            Shape shape = shapes.get(value);
            if (shape != null) {
                return !shape.name.isEmpty() && names.get(shape.name) == 1 ? "名称:" + shape.name : "路径:" + shape.path;
            }
        } else if (GROUP_ID.equals(key) && groupIds.containsKey(value)) {
            return "组:" + groupIds.get(value);
        } else {
            boolean identifier = COMMON_TIME.equals(node) && ID.equals(key);
            boolean reference = TIME_REFERENCE.equals(node) && VALUE.equals(key);
            boolean timingPointer = identifier || reference;
            if (timingPointer && timingIds.containsKey(value)) {
                return "节点:" + timingIds.get(value);
            }
        }
        return value;
    }

    private void token(String raw) {
        String text = Objects.toString(raw, "");
        if (data.length() <= MAX_TEXT) {
            data.append(text.length()).append(':');
            data.append(text, 0, Math.min(text.length(), MAX_TEXT + 1));
        }
    }

    /** 同名形状使用组内路径区分，唯一名称可跨对象 ID 重编配对。@author WangYunL */
    private static final class Shape {
        final String name;
        final String path;

        Shape(String name, String path) {
            this.name = name;
            this.path = path;
        }
    }
}
