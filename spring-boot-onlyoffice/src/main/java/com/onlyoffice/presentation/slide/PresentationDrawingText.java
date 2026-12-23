package com.onlyoffice.presentation.slide;

import org.w3c.dom.Element;
import org.w3c.dom.Node;

/** 放映前检查共用空白和 DrawingML 文本判定。@author WangYunL */
public final class PresentationDrawingText {
    private static final int MAX_DEPTH = 128;

    private PresentationDrawingText() {
    }

    static boolean containsText(Element element) {
        return containsText(element, 0);
    }

    private static boolean containsText(Element element, int depth) {
        if (depth > MAX_DEPTH) {
            throw PresentationSlideMap.limit("幻灯片文字嵌套层级过多");
        }
        boolean text = element != null && "t".equals(element.getLocalName());
        for (Node node = element == null ? null : element.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node.getNodeType() == Node.ELEMENT_NODE && containsText((Element) node, depth + 1)) {
                return true;
            }
            if (text && node.getNodeValue() != null && !blank(node.getNodeValue())) {
                return true;
            }
        }
        return false;
    }

    public static boolean blank(String value) {
        return value.codePoints().allMatch(point -> Character.isWhitespace(point)
            || Character.isSpaceChar(point) || Character.getType(point) == Character.FORMAT);
    }
}
