package com.onlyoffice.presentation.slide;

import com.fasterxml.jackson.annotation.JsonInclude;

import org.apache.poi.sl.usermodel.Placeholder;
import org.apache.poi.xslf.usermodel.XSLFSimpleShape;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTextShape;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.awt.geom.AffineTransform;
import java.util.ArrayList;
import java.util.List;

import static com.onlyoffice.presentation.slide.PresentationInspectionGeometry.child;
import static com.onlyoffice.presentation.slide.PresentationInspectionGeometry.flag;

/** 按源页读取可复核的放映前问题，保留对象路径及预览位置。@author WangYunL */
public final class PresentationSlideInspection {
    private static final String PRESENTATION = "http://schemas.openxmlformats.org/presentationml/2006/main";
    private static final String STRICT_PRESENTATION = "http://purl.oclc.org/ooxml/presentationml/main";
    private static final String DECORATIVE = "http://schemas.microsoft.com/office/drawing/2017/decorative";
    private static final String GROUP = "grpSp";
    private static final String SHAPE = "sp";
    private static final String PICTURE = "pic";
    private static final String GRAPHIC_FRAME = "graphicFrame";
    private static final String DRAWING = "http://schemas.openxmlformats.org/drawingml/2006/";
    private static final String STRICT_DRAWING = "http://purl.oclc.org/ooxml/drawingml/";
    private static final String HIDDEN = "hidden";
    private static final String DESCRIPTION = "descr";
    private static final String TITLE = "title";
    private static final String HOVER = "hover";
    private static final int MAX_DEPTH = 128;
    private static final int MAX_FINDINGS = 100;
    private static final int NAME_LIMIT = 180;
    private final PresentationInspectionGeometry geometry;
    private final PresentationLinkTargets targets;
    private final PresentationSlideLinks slideLinks;
    private final PresentationMediaDependencies media;
    private final List<Finding> findings = new ArrayList<>();
    private final List<Finding> linkFindings = new ArrayList<>();
    private int count;
    private PresentationInspectionGeometry.ReportBox linkBox;

    private PresentationSlideInspection(XSLFSlide slide, PresentationInspectionGeometry geometry, PresentationLinkTargets targets) {
        this.geometry = geometry;
        this.targets = targets;
        this.slideLinks = new PresentationSlideLinks(slide, targets, this::inspectLink);
        this.media = new PresentationMediaDependencies(slide.getPackagePart());
    }

    static Sheet read(XSLFSlide slide, PresentationInspectionGeometry geometry, PresentationLinkTargets targets) {
        PresentationSlideInspection inspection = new PresentationSlideInspection(slide, geometry, targets);
        Node root = slide.getXmlObject().getDomNode();
        Element tree = child(child(root, "cSld"), "spTree");
        inspection.inspect(tree, "", new AffineTransform(), 0);
        inspection.findings.addAll(inspection.linkFindings.subList(0,
            Math.min(inspection.linkFindings.size(), MAX_FINDINGS - inspection.findings.size())));
        return new Sheet(title(slide), inspection.count, inspection.findings);
    }

    /** 封面常用居中标题占位符，普通标题缺失时也可供检查清单核对。@author WangYunL */
    private static String title(XSLFSlide slide) {
        String title = slide.getTitle();
        if (title == null || PresentationDrawingText.blank(title)) {
            XSLFSimpleShape centered = slide.getPlaceholder(Placeholder.CENTERED_TITLE);
            title = centered instanceof XSLFTextShape ? ((XSLFTextShape) centered).getText() : "";
        }
        return title == null ? "" : limited(title.trim());
    }

    private void inspect(Element tree, String prefix, AffineTransform parent, int depth) {
        if (depth > MAX_DEPTH) {
            throw PresentationSlideMap.limit("幻灯片图形嵌套层级过多");
        }
        int ordinal = 0;
        for (Node node = tree == null ? null : tree.getFirstChild(); node != null; node = node.getNextSibling()) {
            String kind = kind(node);
            if (kind != null) {
                inspectObject((Element) node, kind, prefix + ++ordinal, parent, depth);
            }
        }
    }

    private void inspectObject(Element shape, String kind, String path, AffineTransform parent, int depth) {
        Element nonVisual = nonVisual(shape, kind);
        Element descriptor = child(nonVisual, "cNvPr");
        if (flag(descriptor, HIDDEN)) {
            return;
        }
        PresentationInspectionGeometry.ReportBox box = geometry.locate(shape, parent);
        linkBox = box;
        slideLinks.inspectShapeLinks(shape, path, depth);
        if (GROUP.equals(kind)) {
            inspect(shape, path + ".", PresentationInspectionGeometry.group(shape, parent), depth + 1);
            return;
        }
        String name = descriptor == null ? "" : descriptor.getAttribute("name").trim();
        String label = name.isEmpty() ? defaultName(kind) : limited(name);
        if (box != null && box.outside) {
            add("outside", path, label, box);
        }
        if (SHAPE.equals(kind) && emptyPlaceholder(nonVisual, shape)) {
            add("placeholder", path, label, box);
        }
        Element data = GRAPHIC_FRAME.equals(kind) ? child(child(shape, "graphic"), "graphicData") : null;
        String alternativeFinding = alternativeFinding(data, kind);
        if (alternativeFinding != null && missingAlternativeText(descriptor)) {
            add(alternativeFinding, path, label, box);
        }
        inspectTable(data, path, label, box);
        inspectMedia(shape, path, label, box);
    }

    /** 同一对象的多个媒体问题各有稳定位置键，预览复用宿主外框。@author WangYunL */
    private void inspectMedia(Element shape, String path, String label, PresentationInspectionGeometry.ReportBox box) {
        int[] index = {0};
        media.inspect(shape, (code, detail) -> add(code, path + "/media" + ++index[0], label, box, detail));
    }

    /** 图表和 SmartArt 从图形框的声明识别，和图片共用替代文字及装饰性规则。@author WangYunL */
    static String alternativeFinding(Element data, String kind) {
        if (PICTURE.equals(kind)) {
            return "alt";
        }
        if (data == null) {
            return null;
        }
        switch (data.getAttribute("uri")) {
            case DRAWING + "chart":
            case STRICT_DRAWING + "chart":
                return "chart-alt";
            case DRAWING + "diagram":
            case STRICT_DRAWING + "diagram":
                return "diagram-alt";
            default:
                return null;
        }
    }

    /** 表格检查沿用源对象路径，空白标题的列号随说明交给清单和 CSV。@author WangYunL */
    private void inspectTable(Element data, String path, String label, PresentationInspectionGeometry.ReportBox box) {
        Element table = PresentationTableAccessibility.table(data);
        if (table == null) {
            return;
        }
        if (PresentationTableAccessibility.missingHeader(table)) {
            add("table-header", path, label, box);
        }
        String blankHeaders = PresentationTableAccessibility.blankHeaderDetail(table);
        if (!blankHeaders.isEmpty()) {
            add("table-header-blank", path, label, box, blankHeaders);
        }
        if (PresentationTableAccessibility.mergedCells(table)) {
            add("table-merged", path, label, box);
        }
    }

    /** 隐藏页附带源页号，前端可用同一份预览核对链接目标。@author WangYunL */
    private void inspectLink(PresentationSlideLinks.Link link) {
        PresentationLinkTargets.Target target = link.target;
        String path = link.position + "/" + link.trigger;
        String trigger = HOVER.equals(link.trigger) ? "鼠标悬停" : "单击";
        if (target.broken) {
            addLink("broken-link", path, link.label, trigger + " · 链接关系或目标幻灯片缺失", null);
        } else if (targets.hiddenSlide(target.slide)) {
            addLink("hidden-link", path, link.label, trigger + " · 目标是第 " + target.slide + " 张隐藏幻灯片", target.slide);
        }
    }

    private void addLink(String code, String path, String name, String detail, Integer targetPage) {
        count++;
        if (linkFindings.size() < MAX_FINDINGS) {
            linkFindings.add(new Finding(code, path, name, linkBox, detail, targetPage));
        }
    }

    private static boolean emptyPlaceholder(Element nonVisual, Element shape) {
        Element placeholder = child(child(nonVisual, "nvPr"), "ph");
        if (placeholder == null) {
            return false;
        }
        switch (placeholder.getAttribute("type")) {
            case "dt":
            case "sldNum":
            case "hdr":
            case "ftr":
                return false;
            default:
                return !PresentationDrawingText.containsText(child(shape, "txBody"));
        }
    }

    static boolean missingAlternativeText(Element descriptor) {
        if (descriptor == null) {
            return true;
        }
        if (!PresentationDrawingText.blank(descriptor.getAttribute(DESCRIPTION))
            || !PresentationDrawingText.blank(descriptor.getAttribute(TITLE))) {
            return false;
        }
        Element extensions = child(descriptor, "extLst");
        for (Node entry = extensions == null ? null : extensions.getFirstChild(); entry != null; entry = entry.getNextSibling()) {
            if (entry.getNodeType() == Node.ELEMENT_NODE) {
                Element mark = child((Element) entry, "decorative");
                if (mark != null && DECORATIVE.equals(mark.getNamespaceURI()) && flag(mark, "val")) {
                    return false;
                }
            }
        }
        return true;
    }

    private void add(String code, String path, String name, PresentationInspectionGeometry.ReportBox box) {
        add(code, path, name, box, null);
    }

    private void add(String code, String path, String name, PresentationInspectionGeometry.ReportBox box, String detail) {
        count++;
        if (findings.size() < MAX_FINDINGS) {
            findings.add(new Finding(code, path, name, box, detail, null));
        }
    }

    private static String limited(String value) {
        return PresentationLinkTargets.excerpt(value, NAME_LIMIT);
    }

    static String kind(Node node) {
        String namespace = node.getNamespaceURI();
        boolean presentation = PRESENTATION.equals(namespace) || STRICT_PRESENTATION.equals(namespace);
        if (node.getNodeType() != Node.ELEMENT_NODE || !presentation) {
            return null;
        }
        switch (node.getLocalName()) {
            case SHAPE:
            case PICTURE:
            case GROUP:
            case GRAPHIC_FRAME:
            case "cxnSp":
                return node.getLocalName();
            default:
                return null;
        }
    }

    static Element nonVisual(Element shape, String kind) {
        String tag = "nv" + Character.toUpperCase(kind.charAt(0)) + kind.substring(1) + "Pr";
        return child(shape, tag);
    }

    private static String defaultName(String kind) {
        switch (kind) {
            case SHAPE: return "形状";
            case PICTURE: return "图片";
            case GRAPHIC_FRAME: return "图形框";
            default: return "连接线";
        }
    }

    /** 记录源页标题、问题总数和前一百项。@author WangYunL */
    public static final class Sheet {
        public final String title;
        public final int count;
        public final List<Finding> findings;

        Sheet(String title, int count, List<Finding> findings) {
            this.title = title;
            this.count = count;
            this.findings = findings;
        }
    }

    /** 无显式对象坐标时仍交付检查结果，已解析的隐藏页目标可直接预览。@author WangYunL */
    static final class Finding {
        public final String code;
        public final String path;
        public final String name;
        @JsonInclude(JsonInclude.Include.NON_NULL)
        public final String detail;
        @JsonInclude(JsonInclude.Include.NON_NULL)
        public final Integer targetPage;
        @JsonInclude(JsonInclude.Include.NON_NULL)
        public final PresentationInspectionGeometry.ReportBox box;

        Finding(String code, String path, String name, PresentationInspectionGeometry.ReportBox box,
                String detail, Integer targetPage) {
            this.code = code;
            this.path = path;
            this.name = name;
            this.detail = detail;
            this.targetPage = targetPage;
            this.box = box;
        }
    }
}
