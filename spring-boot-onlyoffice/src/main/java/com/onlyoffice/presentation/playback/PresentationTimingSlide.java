package com.onlyoffice.presentation.playback;

import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** 仅修改切换元素的触发字段，保留切换效果、动画和兼容分支。@author WangYunL */
final class PresentationTimingSlide {
    private static final String MARKUP = "http://schemas.openxmlformats.org/markup-compatibility/2006";
    private static final String ALTERNATE = "AlternateContent";
    private static final String TRANSITION = "transition";
    private static final String TIMING = "timing";
    private static final String EXTENSIONS = "extLst";
    private static final String CHOICE = "Choice";
    private static final String FALLBACK = "Fallback";
    private static final String CLICK = "advClick";
    private static final String DELAY = "advTm";

    private PresentationTimingSlide() {
    }

    static void apply(Element slide, PresentationTimingPlan.Setting setting) {
        String namespace = slide.getNamespaceURI();
        List<Element> transitions = new ArrayList<>();
        for (Node node = slide.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (matching(node, namespace, TRANSITION)) {
                transitions.add((Element) node);
            } else if (matching(node, MARKUP, ALTERNATE)) {
                collectAlternatives(node, namespace, transitions);
            }
        }
        if (transitions.isEmpty()) {
            transitions.add(create(slide, namespace));
        }
        for (Element element : transitions) {
            element.setAttribute(CLICK, setting.click ? "1" : "0");
            if (setting.delay == null) {
                element.removeAttribute(DELAY);
            } else {
                element.setAttribute(DELAY, setting.delay.toString());
            }
        }
    }

    private static void collectAlternatives(Node alternate, String namespace, List<Element> transitions) {
        int original = transitions.size();
        List<Element> branchesWithoutTransition = new ArrayList<>();
        for (Node branch = alternate.getFirstChild(); branch != null; branch = branch.getNextSibling()) {
            if (!matching(branch, MARKUP, CHOICE) && !matching(branch, MARKUP, FALLBACK)) {
                continue;
            }
            int beforeBranch = transitions.size();
            for (Node node = branch.getFirstChild(); node != null; node = node.getNextSibling()) {
                if (matching(node, namespace, TRANSITION)) {
                    transitions.add((Element) node);
                }
            }
            if (beforeBranch == transitions.size()) {
                branchesWithoutTransition.add((Element) branch);
            }
        }
        // 仅对确实包含切换设置的兼容包装补齐其它分支，使其同样应用换片触发。@author WangYunL
        if (transitions.size() > original) {
            for (Element branch : branchesWithoutTransition) {
                transitions.add(create(branch, namespace));
            }
        }
    }

    private static Element create(Element parent, String namespace) {
        String prefix = parent.lookupPrefix(namespace);
        Element result = parent.getOwnerDocument().createElementNS(namespace, prefix == null ? TRANSITION : prefix + ":" + TRANSITION);
        for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (afterTransition(node, namespace)) {
                parent.insertBefore(result, node);
                return result;
            }
        }
        parent.appendChild(result);
        return result;
    }

    private static boolean afterTransition(Node node, String namespace) {
        if (matching(node, namespace, TIMING) || matching(node, namespace, EXTENSIONS)) {
            return true;
        }
        if (matching(node, MARKUP, ALTERNATE)) {
            for (Node branch = node.getFirstChild(); branch != null; branch = branch.getNextSibling()) {
                for (Node child = branch.getFirstChild(); child != null; child = child.getNextSibling()) {
                    if (matching(child, namespace, TIMING) || matching(child, namespace, EXTENSIONS)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static boolean matching(Node node, String namespace, String name) {
        return name.equals(node.getLocalName()) && Objects.equals(namespace, node.getNamespaceURI());
    }
}
