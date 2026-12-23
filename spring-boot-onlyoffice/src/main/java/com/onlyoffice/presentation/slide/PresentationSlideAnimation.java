package com.onlyoffice.presentation.slide;

import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.StringJoiner;
import java.util.function.Predicate;

import static com.onlyoffice.presentation.slide.PresentationInspectionGeometry.child;

/** 幻灯片时间线指纹与可读动画摘要，按源演示文稿顺序读取。@author WangYunL */
final class PresentationSlideAnimation {
    static final int MAX_SUMMARIES = 12;
    private static final int SUMMARY_LENGTH = 240;
    private static final String DELAY = "delay";
    public final boolean readable;
    public final String fingerprint;
    public final int count;
    public final List<String> summaries;

    private PresentationSlideAnimation(boolean readable, String fingerprint, int count, List<String> summaries) {
        this.readable = readable;
        this.fingerprint = fingerprint;
        this.count = count;
        this.summaries = summaries;
    }

    static PresentationSlideAnimation read(XSLFSlide slide) {
        Element timing = child(slide.getXmlObject().getDomNode(), "timing");
        if (timing == null) {
            return new PresentationSlideAnimation(true, "", 0, Collections.emptyList());
        }
        PresentationAnimationTree tree = new PresentationAnimationTree();
        String fingerprint = tree.read(timing, slide);
        if (fingerprint == null) {
            return new PresentationSlideAnimation(false, "", 0, Collections.emptyList());
        }
        List<Element> effects = tree.effects();
        int shown = Math.min(effects.size(), MAX_SUMMARIES);
        List<String> summaries = new ArrayList<>(shown);
        for (int index = 0; index < shown; index++) {
            summaries.add(PresentationLinkTargets.excerpt(describe(effects.get(index), tree), SUMMARY_LENGTH));
        }
        return new PresentationSlideAnimation(true, fingerprint, effects.size(), summaries);
    }

    private static String describe(Element effect, PresentationAnimationTree tree) {
        StringJoiner summary = new StringJoiner(" · ");
        Element target = first(effect, item -> "spTgt".equals(item.getLocalName()));
        if (target != null) {
            String label = tree.shapeLabel(target.getAttribute("spid"));
            summary.add(label.isEmpty() ? "目标对象待核对" : label);
        }
        summary.add(effectClass(effect.getAttribute(PresentationAnimationTree.PRESET_CLASS)));
        String id = effect.getAttribute(PresentationAnimationTree.PRESET_ID);
        if (!id.isEmpty()) {
            summary.add("效果编号 " + id);
        }
        String start = startMode(effect.getAttribute("nodeType"));
        if (!start.isEmpty()) {
            summary.add(start);
        }
        Element duration = first(effect, item -> PresentationAnimationTree.COMMON_TIME.equals(item.getLocalName())
            && numeric(item.getAttribute("dur")));
        if (duration != null) {
            summary.add("时长 " + duration.getAttribute("dur") + " 毫秒");
        }
        Element condition = child(child(effect, "stCondLst"), "cond");
        if (condition != null && numeric(condition.getAttribute(DELAY))) {
            summary.add("延时 " + condition.getAttribute(DELAY) + " 毫秒");
        }
        return summary.toString();
    }

    private static Element first(Element root, Predicate<Element> match) {
        if (match.test(root)) {
            return root;
        }
        for (Node item = root.getFirstChild(); item != null; item = item.getNextSibling()) {
            if (item instanceof Element) {
                Element result = first((Element) item, match);
                if (result != null) {
                    return result;
                }
            }
        }
        return null;
    }

    private static boolean numeric(String value) {
        return !value.isEmpty() && value.length() <= 10 && value.chars().allMatch(Character::isDigit);
    }

    private static String effectClass(String code) {
        switch (code) {
            case "entr": return "进入";
            case "exit": return "退出";
            case "emph": return "强调";
            case "path": return "动作路径";
            case "medi": return "媒体动作";
            default: return "对象效果";
        }
    }

    private static String startMode(String code) {
        switch (code) {
            case "clickEffect": return "单击时";
            case "withEffect": return "与上一动画同时";
            case "afterEffect": return "上一动画之后";
            default: return "";
        }
    }
}
