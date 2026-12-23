package com.onlyoffice.presentation.slide;

import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.apache.poi.openxml4j.opc.PackagePart;
import org.apache.poi.openxml4j.opc.PackageRelationship;
import org.apache.poi.openxml4j.opc.TargetMode;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.HashSet;
import java.util.Set;
import java.util.function.BiConsumer;

/** 读取原稿对象保存的媒体关系，不连接外部地址或打开本地路径。@author WangYunL */
public final class PresentationMediaDependencies {
    private static final String DRAWING = "http://schemas.openxmlformats.org/drawingml/2006/main";
    private static final String STRICT_DRAWING = "http://purl.oclc.org/ooxml/drawingml/main";
    private static final String PPT_MEDIA = "http://schemas.microsoft.com/office/powerpoint/2010/main";
    private static final String PRESENTATION = "http://schemas.openxmlformats.org/presentationml/2006/main";
    private static final String STRICT_PRESENTATION = "http://purl.oclc.org/ooxml/presentationml/main";
    private static final String REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    private static final String STRICT_REL = "http://purl.oclc.org/ooxml/officeDocument/relationships";
    private static final String EXTERNAL = "media-external";
    static final String MISSING = "media-missing";
    public static final String IMAGE_LABEL = "图片";
    private static final String MEDIA_ELEMENT = "media";
    private static final String SOUND = "snd";
    private static final String SOUND_TARGET = "sndTgt";
    private static final String KEY_SEPARATOR = "\n";
    private static final int MAX_DEPTH = 128;
    private static final int TARGET_PREVIEW = 320;
    private final PackagePart slide;

    PresentationMediaDependencies(PackagePart slide) {
        this.slide = slide;
    }

    void inspect(Element shape, BiConsumer<String, String> finding) {
        Set<String> seen = new HashSet<>();
        references(shape, (id, media) -> inspectReference(id, media, finding, seen));
    }

    /** 将对象中的媒体关系编号交给稿件模型或只读诊断解析。@author WangYunL */
    public static void references(Element shape, BiConsumer<String, String> reference) {
        walk(shape, reference, 0);
    }

    private static void walk(Element element, BiConsumer<String, String> reference, int depth) {
        if (depth > MAX_DEPTH) {
            throw PresentationSlideMap.limit("幻灯片媒体嵌套层级过多");
        }
        String media = mediaLabel(element);
        if (media != null) {
            reference.accept(relationship(element, "link"), media);
            reference.accept(relationship(element, "embed"), media);
        }
        for (Node child = element.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child.getNodeType() == Node.ELEMENT_NODE) {
                walk((Element) child, reference, depth + 1);
            }
        }
    }

    /** 外部关系只显示保存的目标，内部关系检查包内目标是否存在。@author WangYunL */
    private void inspectReference(String id, String media, BiConsumer<String, String> finding, Set<String> seen) {
        if (id.isEmpty()) {
            return;
        }
        PackageRelationship relation = slide.getRelationship(id);
        if (relation == null) {
            publish(MISSING, "关系 " + id, media, finding, seen);
        } else if (relation.getTargetMode() == TargetMode.EXTERNAL) {
            publish(EXTERNAL, relation.getTargetURI().toString(), media, finding, seen);
        } else if (!embeddedPartExists(relation)) {
            publish(MISSING, "包内媒体部件 " + relation.getTargetURI(), media, finding, seen);
        }
    }

    private boolean embeddedPartExists(PackageRelationship relation) {
        try {
            return slide.getRelatedPart(relation) != null;
        } catch (InvalidFormatException | IllegalArgumentException ignored) {
            // POI 遇到已声明但不存在的媒体部件可抛出参数异常，仍保留可生成的预览。@author WangYunL
            return false;
        }
    }

    private static void publish(String code, String target, String media, BiConsumer<String, String> finding, Set<String> seen) {
        if (seen.add(code + KEY_SEPARATOR + target)) {
            finding.accept(code, media + " · " + PresentationLinkTargets.excerpt(target, TARGET_PREVIEW));
        }
    }

    /** 同时读取标准和 Strict 包的关系属性。@author WangYunL */
    public static String relationship(Element element, String name) {
        String value = element.getAttributeNS(REL, name);
        return value.isEmpty() ? element.getAttributeNS(STRICT_REL, name) : value;
    }

    /** 同时识别对象媒体、切换声音及动画声音目标。@author WangYunL */
    private static String mediaLabel(Element element) {
        String name = element.getLocalName();
        String namespace = element.getNamespaceURI();
        if (PPT_MEDIA.equals(namespace) && MEDIA_ELEMENT.equals(name)) {
            return "音视频";
        }
        boolean presentation = PRESENTATION.equals(namespace) || STRICT_PRESENTATION.equals(namespace);
        boolean presentationSound = SOUND.equals(name) || SOUND_TARGET.equals(name);
        if (presentation && presentationSound) {
            return "音频";
        }
        if (!DRAWING.equals(namespace) && !STRICT_DRAWING.equals(namespace)) {
            return null;
        }
        switch (name) {
            case "blip":
                return IMAGE_LABEL;
            case "audioFile":
            case "wavAudioFile":
            case SOUND:
                return "音频";
            case "videoFile":
            case "quickTimeFile":
                return "视频";
            default:
                return null;
        }
    }
}
