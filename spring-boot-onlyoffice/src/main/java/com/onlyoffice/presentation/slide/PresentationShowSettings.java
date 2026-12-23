package com.onlyoffice.presentation.slide;

import org.apache.poi.ooxml.util.DocumentHelper;
import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.apache.poi.openxml4j.opc.PackagePart;
import org.apache.poi.openxml4j.opc.PackageRelationship;
import org.apache.poi.openxml4j.opc.TargetMode;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.SAXException;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static com.onlyoffice.presentation.slide.PresentationInspectionGeometry.child;

/** 读取 PPTX 内保存的整份文稿放映选项。@author WangYunL */
public final class PresentationShowSettings {
    public static final String TRANSITIONAL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/presProps";
    public static final String STRICT = "http://purl.oclc.org/ooxml/officeDocument/relationships/presProps";
    private static final String PROPERTIES_ROOT = "presentationPr";
    private static final String CUSTOM = "custShow";
    private static final String ID = "id";
    private static final String SLIDE = "sld";
    public final boolean loop;
    public final boolean useTimings;
    public final boolean narration;
    public final boolean animation;
    public final String mode;
    public final Scope scope;

    private PresentationShowSettings(Element settings, Scope scope) {
        loop = flag(settings, "loop", false);
        useTimings = flag(settings, "useTimings", true);
        narration = flag(settings, "showNarration", false);
        animation = flag(settings, "showAnimation", true);
        mode = child(settings, "kiosk") != null ? "kiosk" : child(settings, "browse") != null ? "browse" : "present";
        this.scope = scope;
    }

    /** 只读取同一包中的内部属性关系，读取异常留为空，不影响静态页面对照。@author WangYunL */
    static PresentationShowSettings read(XMLSlideShow show, List<XSLFSlide> slides) {
        PackagePart owner = show.getPackagePart();
        try {
            PackageRelationship relation = properties(owner);
            if (relation == null) {
                return new PresentationShowSettings(null, Scope.all());
            }
            if (relation.getTargetMode() != TargetMode.INTERNAL) {
                return null;
            }
            try (InputStream source = owner.getRelatedPart(relation).getInputStream()) {
                Element root = DocumentHelper.readDocument(source).getDocumentElement();
                if (!PROPERTIES_ROOT.equals(root.getLocalName())) {
                    return null;
                }
                Element settings = child(root, "showPr");
                return new PresentationShowSettings(settings, showScope(show, slides, settings));
            }
        } catch (IOException | InvalidFormatException | SAXException ignored) {
            return null;
        }
    }

    /** 读取与另存副本共用规范的放映属性关系。@author WangYunL */
    public static PackageRelationship properties(PackagePart owner) throws InvalidFormatException {
        for (PackageRelationship relation : owner.getRelationships()) {
            String type = relation.getRelationshipType();
            if (TRANSITIONAL.equals(type) || STRICT.equals(type)) {
                return relation;
            }
        }
        return null;
    }

    private static Scope showScope(XMLSlideShow show, List<XSLFSlide> slides, Element settings) {
        Element range = child(settings, "sldRg");
        if (range != null) {
            int start = page(range.getAttribute("st"), slides.size());
            int end = page(range.getAttribute("end"), slides.size());
            return start > 0 && end >= start ? new Scope("range", start, end, "", Collections.emptyList()) : Scope.unknown();
        }
        Element custom = child(settings, CUSTOM);
        if (custom == null) {
            return Scope.all();
        }
        String id = custom.getAttribute(ID);
        if (id.isEmpty()) {
            return Scope.unknown();
        }
        Node list = child(show.getCTPresentation().getDomNode(), "custShowLst");
        for (Node item = list == null ? null : list.getFirstChild(); item != null; item = item.getNextSibling()) {
            if (item instanceof Element && CUSTOM.equals(item.getLocalName()) && id.equals(((Element) item).getAttribute(ID))) {
                return customScope(show.getPackagePart(), slides, (Element) item);
            }
        }
        return Scope.unknown();
    }

    private static Scope customScope(PackagePart owner, List<XSLFSlide> slides, Element show) {
        PresentationLinkTargets targets = new PresentationLinkTargets(slides);
        List<Integer> order = new ArrayList<>();
        Element list = child(show, "sldLst");
        for (Node item = list == null ? null : list.getFirstChild(); item != null; item = item.getNextSibling()) {
            if (item instanceof Element && SLIDE.equals(item.getLocalName())) {
                int index = targets.read(owner, (Element) item).slide;
                if (index == 0 || order.size() >= PresentationSlideMap.MAX_SLIDES) {
                    return Scope.unknown();
                }
                order.add(index);
            }
        }
        return order.isEmpty() ? Scope.unknown()
            : new Scope("custom", 0, 0, PresentationLinkTargets.excerpt(show.getAttribute("name"), 160), order);
    }

    private static int page(String raw, int count) {
        try {
            int number = Integer.parseInt(raw.trim());
            return number > 0 && number <= count ? number : 0;
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    /** 共用相同的缺省配置与 XML 布尔值解释。@author WangYunL */
    public static boolean flag(Element settings, String key, boolean fallback) {
        String raw = settings == null ? "" : settings.getAttribute(key).trim();
        return raw.isEmpty() ? fallback : "true".equals(raw) || "1".equals(raw);
    }

    /** 范围保留源页码，自定义播放顺序不使用内部关系编号。@author WangYunL */
    public static final class Scope {
        public final String kind;
        public final int start;
        public final int end;
        public final String name;
        public final List<Integer> slides;

        Scope(String kind, int start, int end, String name, List<Integer> slides) {
            this.kind = kind;
            this.start = start;
            this.end = end;
            this.name = name;
            this.slides = slides;
        }

        static Scope all() {
            return new Scope("all", 0, 0, "", Collections.emptyList());
        }

        public static Scope unknown() {
            return new Scope("unknown", 0, 0, "", Collections.emptyList());
        }
    }
}
