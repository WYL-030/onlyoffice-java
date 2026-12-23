package com.onlyoffice.presentation.slide;

import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.util.XMLHelper;
import org.springframework.web.server.ResponseStatusException;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.SAXException;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static com.onlyoffice.presentation.slide.PresentationInspectionGeometry.child;

/** 在幻灯片模型无法打开时，直接读取经过预算校验的 ZIP XML 部件。@author WangYunL */
final class PresentationUnreadableMedia {
    private static final String SLIDE_ID = "sldId";
    private static final String SLIDE_RELATION = "/slide";
    private static final String DOCUMENT_RELATION = "/officeDocument";
    private static final String TYPE = "Type";
    private static final String TARGET = "Target";
    private static final String INTERNAL_MODE = "Internal";
    private static final String ROOT = "/";
    private static final String ABOVE_ROOT = "/../";
    private static final int MAX_DISPLAYED = 5;
    private static final int DETAIL_LENGTH = 220;

    private PresentationUnreadableMedia() {
    }

    /** 诊断仅在预算检查通过且稿件读取失败后执行，不改写源包。@author WangYunL */
    static String describe(Path source) {
        Set<String> issues = new LinkedHashSet<>();
        try (ZipSecureFile archive = new ZipSecureFile(source.toFile())) {
            String presentation = presentationPart(archive);
            if (presentation != null) {
                inspectSlides(archive, presentation, issues);
            }
        } catch (IOException | SAXException | IllegalArgumentException | ResponseStatusException ignored) {
            // 回退诊断失败时仍保留原错误和此前已确认的引用。@author WangYunL
        }
        if (issues.isEmpty()) {
            return "";
        }
        String firstIssues = issues.stream().limit(MAX_DISPLAYED).collect(Collectors.joining("。 "));
        return "无法生成演示文稿预览。检查到以下媒体引用缺失。 " + firstIssues + "。"
            + (issues.size() > MAX_DISPLAYED ? "仅显示前 5 处。" : "");
    }

    private static String presentationPart(ZipSecureFile archive) throws IOException, SAXException {
        for (Element relation : relationships(archive, "").values()) {
            if (relation.getAttribute(TYPE).endsWith(DOCUMENT_RELATION)) {
                return internalPart("", relation);
            }
        }
        return null;
    }

    private static void inspectSlides(ZipSecureFile archive, String presentation, Set<String> issues)
        throws IOException, SAXException {
        Element order = child(read(archive, presentation), "sldIdLst");
        Map<String, Element> relations = relationships(archive, presentation);
        int number = 0;
        for (Node node = order == null ? null : order.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (!element(node, SLIDE_ID)) {
                continue;
            }
            if (++number > PresentationSlideMap.MAX_SLIDES || issues.size() > MAX_DISPLAYED) {
                break;
            }
            String id = PresentationMediaDependencies.relationship((Element) node, "id");
            Element relation = relations.get(id);
            if (relation != null && relation.getAttribute(TYPE).endsWith(SLIDE_RELATION)) {
                String slide = internalPart(presentation, relation);
                if (slide != null) {
                    inspectSlide(archive, slide, number, issues);
                }
            }
        }
    }

    private static void inspectSlide(ZipSecureFile archive, String slide, int number, Set<String> issues) {
        try {
            Element tree = child(child(read(archive, slide), "cSld"), "spTree");
            if (tree == null) {
                return;
            }
            Map<String, Element> relations = relationships(archive, slide);
            PresentationMediaDependencies.references(tree, (id, media) -> {
                String part = internalPart(slide, relations.get(id));
                if (part != null && missing(archive, part) && issues.size() <= MAX_DISPLAYED) {
                    issues.add("第 " + number + " 张 · " + media + " · " + PresentationLinkTargets.excerpt(part, DETAIL_LENGTH));
                }
            });
        } catch (IOException | SAXException | IllegalArgumentException | ResponseStatusException ignored) {
            // 单页损坏时继续核对后面的源页，保留原始编号。@author WangYunL
        }
    }

    /** 解析包内相对目标，输出的是 ZIP 条目名，不访问文件系统。@author WangYunL */
    private static String internalPart(String owner, Element relation) {
        if (relation == null) {
            return null;
        }
        String mode = relation.getAttribute("TargetMode");
        String target = relation.getAttribute(TARGET);
        boolean internal = mode.isEmpty() || INTERNAL_MODE.equals(mode);
        if (!internal || target.isEmpty()) {
            return null;
        }
        try {
            URI reference = URI.create(target);
            if (reference.isAbsolute() || reference.getRawAuthority() != null || reference.getRawQuery() != null) {
                return null;
            }
            URI resolved = URI.create(ROOT + owner).resolve(reference).normalize();
            String path = resolved.getRawPath();
            if (path != null && path.startsWith(ROOT) && !path.startsWith(ABOVE_ROOT)) {
                return path.substring(1);
            }
        } catch (IllegalArgumentException ignored) {
            // 无法识别的目标不作为缺件证据。@author WangYunL
        }
        return null;
    }

    private static boolean missing(ZipSecureFile archive, String path) {
        if (archive.getEntry(path) != null) {
            return false;
        }
        String decoded = URI.create(ROOT + path).getPath().substring(1);
        return archive.getEntry(decoded) == null;
    }

    private static Map<String, Element> relationships(ZipSecureFile archive, String owner) throws IOException, SAXException {
        int slash = owner.lastIndexOf('/') + 1;
        String path = owner.substring(0, slash) + "_rels/" + owner.substring(slash) + ".rels";
        Element root = read(archive, path);
        Map<String, Element> records = new LinkedHashMap<>();
        for (Node node = root == null ? null : root.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (element(node, "Relationship")) {
                Element relation = (Element) node;
                records.putIfAbsent(relation.getAttribute("Id"), relation);
            }
        }
        return records;
    }

    private static Element read(ZipSecureFile archive, String path) throws IOException, SAXException {
        ZipArchiveEntry entry = archive.getEntry(path);
        if (entry == null) {
            return null;
        }
        try (InputStream content = archive.getInputStream(entry)) {
            return XMLHelper.newDocumentBuilder().parse(content).getDocumentElement();
        }
    }

    private static boolean element(Node node, String name) {
        return node.getNodeType() == Node.ELEMENT_NODE && name.equals(node.getLocalName());
    }
}
