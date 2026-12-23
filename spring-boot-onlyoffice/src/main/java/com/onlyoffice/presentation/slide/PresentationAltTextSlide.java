package com.onlyoffice.presentation.slide;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import static com.onlyoffice.presentation.slide.PresentationInspectionGeometry.child;
import static com.onlyoffice.presentation.slide.PresentationInspectionGeometry.flag;

/** 按检查清单的对象计数规则定位图片、图表或 SmartArt。@author WangYunL */
final class PresentationAltTextSlide {
    private PresentationAltTextSlide() {
    }

    static void apply(Element slide, PresentationAltTextPlan.Entry entry) {
        Element tree = child(child(slide, "cSld"), "spTree");
        if (tree == null) {
            throw missing();
        }
        String[] path = entry.path.split("\\.");
        Element owner = tree;
        for (int index = 0; index < path.length; index++) {
            Element shape = objectAt(owner, Integer.parseInt(path[index]));
            String kind = PresentationSlideInspection.kind(shape);
            Element descriptor = child(PresentationSlideInspection.nonVisual(shape, kind), "cNvPr");
            if (descriptor == null || flag(descriptor, "hidden")) {
                throw missing();
            }
            if (index == path.length - 1) {
                describe(shape, kind, descriptor, entry);
            } else if ("grpSp".equals(kind)) {
                owner = shape;
            } else {
                throw missing();
            }
        }
    }

    private static void describe(Element shape, String kind, Element descriptor, PresentationAltTextPlan.Entry entry) {
        Element graphic = child(child(shape, "graphic"), "graphicData");
        String actual = PresentationSlideInspection.alternativeFinding(graphic, kind);
        if (!entry.code.equals(actual) || !PresentationSlideInspection.missingAlternativeText(descriptor)) {
            throw missing();
        }
        descriptor.setAttribute("descr", entry.description);
    }

    private static Element objectAt(Element owner, int position) {
        int ordinal = 0;
        for (Node node = owner.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (PresentationSlideInspection.kind(node) != null && ++ordinal == position) {
                return (Element) node;
            }
        }
        throw missing();
    }

    private static ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "清单中的对象不存在、已有说明或无法填写，请重新检查");
    }
}
