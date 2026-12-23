package com.onlyoffice.presentation.slide;

import com.onlyoffice.document.storage.DocumentDigest;

import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.apache.poi.openxml4j.opc.PackagePart;
import org.apache.poi.openxml4j.opc.PackageRelationship;
import org.apache.poi.openxml4j.opc.TargetMode;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.w3c.dom.Element;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 解析 PPTX 中保存的目标，关系编号和幻灯片部件命名不作为差异。@author WangYunL */
public final class PresentationLinkTargets {
    private static final String REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    private static final String STRICT_REL = "http://purl.oclc.org/ooxml/officeDocument/relationships";
    private static final String SLIDE_RELATION = "/slide";
    private static final String DIRECT_JUMP = "ppaction://hlinksldjump";
    private static final int CAPACITY = 16;
    private static final int TARGET_PREVIEW = 700;
    private static final int DETAIL_PREVIEW = 240;
    private final Map<String, Integer> slides = new HashMap<>(CAPACITY);
    private final List<String> titles = new ArrayList<>();
    private final BitSet hidden = new BitSet();

    PresentationLinkTargets(List<XSLFSlide> source) {
        for (int index = 0; index < source.size(); index++) {
            XSLFSlide slide = source.get(index);
            slides.put(slide.getPackagePart().getPartName().getName(), index + 1);
            if (slide.isHidden()) {
                hidden.set(index + 1);
            }
            String title = slide.getTitle();
            titles.add(title == null ? "" : excerpt(title.trim(), DETAIL_PREVIEW));
        }
    }

    boolean hiddenSlide(int number) {
        return hidden.get(number);
    }

    Target read(PackagePart owner, Element element) {
        String relationship = element.getAttributeNS(REL, "id");
        if (relationship.isEmpty()) {
            relationship = element.getAttributeNS(STRICT_REL, "id");
        }
        String uri = "";
        int slide = 0;
        boolean unresolved = false;
        boolean broken = false;
        if (!relationship.isEmpty()) {
            PackageRelationship relation = owner.getRelationship(relationship);
            if (relation == null) {
                unresolved = true;
                broken = true;
            } else if (relation.getTargetMode() == TargetMode.EXTERNAL) {
                // 外链以保存的地址文本展示，读取时仅通过包内关系取得。@author WangYunL
                uri = relation.getTargetURI().toString();
            } else if (relation.getRelationshipType().endsWith(SLIDE_RELATION)) {
                slide = resolve(owner, relation);
                unresolved = slide == 0;
                broken = unresolved;
            } else {
                unresolved = true;
            }
        }
        String action = element.getAttribute("action");
        if (slide > 0 && action.isEmpty()) {
            action = DIRECT_JUMP;
        }
        broken = broken || (slide == 0 && DIRECT_JUMP.equals(action));
        return new Target(uri, slide, slide == 0 ? "" : titles.get(slide - 1), action, element.getAttribute("tooltip"), unresolved, broken);
    }

    private int resolve(PackagePart owner, PackageRelationship relationship) {
        try {
            PackagePart target = owner.getRelatedPart(relationship);
            return target == null ? 0 : slides.getOrDefault(target.getPartName().getName(), 0);
        } catch (InvalidFormatException ignored) {
            return 0;
        }
    }

    public static String excerpt(String value, int size) {
        if (value.length() <= size) {
            return value;
        }
        int end = Character.isHighSurrogate(value.charAt(size - 1)) ? size - 1 : size;
        return value.substring(0, end) + "…";
    }

    /** 完整地址和提示参与摘要，展示字数可控。内部页位置由浏览器按内容配对。@author WangYunL */
    static final class Target {
        public final String uri;
        public final int slide;
        public final String slideTitle;
        public final String action;
        public final String tooltip;
        public final boolean unresolved;
        public final String fingerprint;
        final boolean broken;

        Target(String uri, int slide, String slideTitle, String action, String tooltip, boolean unresolved, boolean broken) {
            this.uri = excerpt(uri, TARGET_PREVIEW);
            this.slide = slide;
            this.slideTitle = slideTitle;
            this.action = excerpt(action, DETAIL_PREVIEW);
            this.tooltip = excerpt(tooltip, DETAIL_PREVIEW);
            this.unresolved = unresolved;
            this.broken = broken;
            fingerprint = DocumentDigest.sha256(uri + "\0" + action + "\0" + tooltip + "\0" + unresolved);
        }

        boolean same(Target other) {
            return slide == other.slide && fingerprint.equals(other.fingerprint);
        }
    }
}
