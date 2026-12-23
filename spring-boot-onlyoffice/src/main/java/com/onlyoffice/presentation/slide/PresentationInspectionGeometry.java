package com.onlyoffice.presentation.slide;

import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Rectangle2D;

/** 将图形及组合的 DrawingML 变换还原为幻灯片坐标。@author WangYunL */
public final class PresentationInspectionGeometry {
    private static final double EMU_PER_POINT = 12700;
    private static final double ANGLE_UNIT = 60000;
    private static final double TOLERANCE = EMU_PER_POINT;
    private static final String TRANSFORM = "xfrm";
    private static final String OFFSET = "off";
    private static final String EXTENT = "ext";
    private final double width;
    private final double height;
    private final Rectangle2D canvas;

    /** 使用源幻灯片精确尺寸，避免 POI 整点尺寸舍入造成满版图片误报。@author WangYunL */
    PresentationInspectionGeometry(long cx, long cy) {
        width = cx;
        height = cy;
        canvas = new Rectangle2D.Double(-TOLERANCE, -TOLERANCE, width + 2 * TOLERANCE, height + 2 * TOLERANCE);
    }

    ReportBox locate(Element shape, AffineTransform parent) {
        Element properties = child(shape, "spPr");
        Element transform = child(properties == null ? shape : properties, TRANSFORM);
        Rectangle2D frame = rectangle(transform, OFFSET, EXTENT);
        if (parent == null || frame == null || width <= 0 || height <= 0) {
            return null;
        }
        AffineTransform turn = transform(parent, frame, transform);
        Shape outline = turn.createTransformedShape(new Rectangle2D.Double(0, 0, frame.getWidth(), frame.getHeight()));
        Rectangle2D bounds = outline.getBounds2D();
        boolean outside = !canvas.contains(bounds);
        boolean beyond = outside && !outline.intersects(canvas);
        return new ReportBox(bounds, width, height, outside, beyond);
    }

    static AffineTransform group(Element shape, AffineTransform parent) {
        Element transform = child(child(shape, "grpSpPr"), TRANSFORM);
        Rectangle2D frame = rectangle(transform, OFFSET, EXTENT);
        Rectangle2D inner = rectangle(transform, "chOff", "chExt");
        if (parent == null || frame == null || inner == null) {
            return null;
        }
        AffineTransform absolute = transform(parent, frame, transform);
        absolute.scale(frame.getWidth() / inner.getWidth(), frame.getHeight() / inner.getHeight());
        absolute.translate(-inner.getX(), -inner.getY());
        return absolute;
    }

    private static AffineTransform transform(AffineTransform parent, Rectangle2D frame, Element properties) {
        AffineTransform turn = new AffineTransform(parent);
        double angle = number(properties, "rot") / ANGLE_UNIT;
        turn.translate(frame.getCenterX(), frame.getCenterY());
        turn.rotate(Math.toRadians(angle));
        turn.scale(flag(properties, "flipH") ? -1 : 1, flag(properties, "flipV") ? -1 : 1);
        turn.translate(-frame.getWidth() / 2, -frame.getHeight() / 2);
        return turn;
    }

    private static Rectangle2D rectangle(Element transform, String offset, String extent) {
        Element origin = child(transform, offset);
        Element size = child(transform, extent);
        double cx = number(size, "cx");
        double cy = number(size, "cy");
        if (origin == null || cx <= 0 || cy <= 0) {
            return null;
        }
        return new Rectangle2D.Double(number(origin, "x"), number(origin, "y"), cx, cy);
    }

    public static Element child(Node parent, String local) {
        for (Node node = parent == null ? null : parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node.getNodeType() == Node.ELEMENT_NODE && local.equals(node.getLocalName())) {
                return (Element) node;
            }
        }
        return null;
    }

    static boolean flag(Element element, String attribute) {
        String value = element == null ? "" : element.getAttribute(attribute);
        return "1".equals(value) || "true".equals(value);
    }

    private static long number(Element element, String attribute) {
        if (element == null || !element.hasAttribute(attribute)) {
            return 0;
        }
        return Long.parseLong(element.getAttribute(attribute));
    }

    /** 边框以页宽高归一化，浏览器按当前预览尺寸绘制。@author WangYunL */
    static final class ReportBox {
        public final double left;
        public final double top;
        public final double right;
        public final double bottom;
        public final boolean beyond;
        final boolean outside;

        ReportBox(Rectangle2D bounds, double width, double height, boolean outside, boolean beyond) {
            left = bounds.getMinX() / width;
            top = bounds.getMinY() / height;
            right = bounds.getMaxX() / width;
            bottom = bounds.getMaxY() / height;
            this.outside = outside;
            this.beyond = beyond;
        }
    }
}
