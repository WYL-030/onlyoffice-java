package com.onlyoffice.presentation.playback;

import com.onlyoffice.presentation.slide.PresentationShowSettings;
import com.onlyoffice.presentation.slide.PresentationSlideCopyPackage;

import org.apache.poi.openxml4j.exceptions.OpenXML4JException;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.opc.PackagePart;
import org.apache.poi.openxml4j.opc.PackagePartName;
import org.apache.poi.openxml4j.opc.PackageRelationship;
import org.apache.poi.openxml4j.opc.PackagingURIHelper;
import org.apache.poi.openxml4j.opc.TargetMode;
import org.apache.poi.util.XMLHelper;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.xml.sax.SAXException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import static com.onlyoffice.presentation.slide.PresentationInspectionGeometry.child;

/** 在 OPC 层装载全篇放映配置，按需更新属性部件。@author WangYunL */
final class PresentationPlaybackPackage {
    private static final String OFFICE = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument";
    private static final String STRICT_OFFICE = "http://purl.oclc.org/ooxml/officeDocument/relationships/officeDocument";
    private static final String NAMESPACE = "http://schemas.openxmlformats.org/presentationml/2006/main";
    private static final String STRICT_NAMESPACE = "http://purl.oclc.org/ooxml/presentationml/main";
    private static final String TYPE = "application/vnd.openxmlformats-officedocument.presentationml.presProps+xml";
    private static final String ROOT = "presentationPr";
    private static final String SETTINGS = "showPr";
    private static final String SIGNATURE = "application/vnd.openxmlformats-package.digital-signature";
    private static final String REL_NS = "http://schemas.openxmlformats.org/package/2006/relationships";
    private static final String TYPES = "[Content_Types].xml";
    private static final String SLIDE_RELATION = "/slide";
    private final OPCPackage source;
    private final PackagePart owner;
    private final boolean strict;
    private final PackagePart properties;
    private final Element root;

    PresentationPlaybackPackage(OPCPackage source) throws IOException, OpenXML4JException {
        this.source = source;
        PackageRelationship document = presentation(source);
        strict = STRICT_OFFICE.equals(document.getRelationshipType());
        owner = source.getPart(document);
        if (owner == null) {
            throw new IOException("缺少演示文稿主部件");
        }
        PackageRelationship relation = PresentationShowSettings.properties(owner);
        properties = relation == null ? null : properties(owner, relation);
        root = properties == null ? null : readProperties(properties);
    }

    private static PackageRelationship presentation(OPCPackage source) throws IOException, OpenXML4JException {
        for (PackageRelationship relation : source.getRelationships()) {
            String type = relation.getRelationshipType();
            boolean officeDocument = OFFICE.equals(type) || STRICT_OFFICE.equals(type);
            if (officeDocument && relation.getTargetMode() == TargetMode.INTERNAL) {
                return relation;
            }
        }
        throw new IOException("缺少演示文稿入口关系");
    }

    private static PackagePart properties(PackagePart owner, PackageRelationship relation) throws IOException, OpenXML4JException {
        if (relation.getTargetMode() != TargetMode.INTERNAL) {
            throw new IOException("放映属性关系不是内部部件");
        }
        PackagePart part = owner.getRelatedPart(relation);
        if (part == null || !TYPE.equals(part.getContentType())) {
            throw new IOException("演示文稿缺少有效的放映属性部件");
        }
        return part;
    }

    private static Element readProperties(PackagePart part) throws IOException {
        Element element = readRoot(part);
        String namespace = element.getNamespaceURI();
        boolean presentationNamespace = NAMESPACE.equals(namespace) || STRICT_NAMESPACE.equals(namespace);
        if (!ROOT.equals(element.getLocalName()) || !presentationNamespace) {
            throw new IOException("放映属性部件结构无效");
        }
        return element;
    }

    private static Element readRoot(PackagePart part) throws IOException {
        try (InputStream input = part.getInputStream()) {
            return XMLHelper.newDocumentBuilder().parse(input).getDocumentElement();
        } catch (SAXException failure) {
            throw new IOException("无法读取演示文稿 XML 部件", failure);
        }
    }

    boolean signed() throws OpenXML4JException {
        for (PackagePart part : source.getParts()) {
            if (part.getContentType().startsWith(SIGNATURE) || part.getPartName().getName().startsWith("/_xmlsignatures/")) {
                return true;
            }
        }
        return source.getRelationshipsByType("http://schemas.openxmlformats.org/package/2006/relationships/digital-signature/origin")
            .size() > 0;
    }

    Map<String, Boolean> switches() {
        Element settings = child(root, SETTINGS);
        Map<String, Boolean> values = new LinkedHashMap<>(PlaybackOptions.values().length);
        for (PlaybackOptions option : PlaybackOptions.values()) {
            values.put(option.attribute, PresentationShowSettings.flag(settings, option.attribute, option.fallback));
        }
        return values;
    }

    PresentationPlaybackScope scope() throws IOException {
        return new PresentationPlaybackScope(readRoot(owner), child(root, SETTINGS));
    }

    PresentationPlaybackScope.Choice write(PresentationPlaybackPlan plan, Path snapshot, Path output) throws IOException, OpenXML4JException {
        Map<String, Boolean> current = switches();
        Map<String, Document> updates = new LinkedHashMap<>(4);
        PresentationPlaybackScope scope = plan.scope == null && plan.newShow == null ? null : scope();
        PresentationPlaybackScope.Choice requested = plan.scope;
        if (plan.newShow != null) {
            checkShowPages(scope, plan.newShow);
            requested = scope.add(plan.newShow, strict);
            updates.put(entryName(owner.getPartName()), scope.getMainDocument());
        }
        boolean newScope = scope != null && !scope.current.same(requested);
        if (!newScope && plan.changes.entrySet().stream().noneMatch(change -> !change.getValue().equals(current.get(change.getKey())))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "放映设置没有变化");
        }
        Element parent = root == null ? newRoot() : root;
        Element settings = child(parent, SETTINGS);
        if (settings == null) {
            settings = parent.getOwnerDocument().createElementNS(parent.getNamespaceURI(), "p:" + SETTINGS);
            // 放映设置排在最近使用颜色与扩展列表之前。@author WangYunL
            Element colors = child(parent, "clrMru");
            parent.insertBefore(settings, colors == null ? child(parent, "extLst") : colors);
        }
        for (Map.Entry<String, Boolean> change : plan.changes.entrySet()) {
            if (!change.getValue().equals(current.get(change.getKey()))) {
                settings.setAttribute(change.getKey(), change.getValue() ? "1" : "0");
            }
        }
        if (newScope) {
            scope.apply(settings, requested);
        }
        if (properties == null) {
            writeNewProperties(snapshot, output, parent.getOwnerDocument(), updates);
        } else {
            updates.put(entryName(properties.getPartName()), parent.getOwnerDocument());
            PresentationSlideCopyPackage.save(snapshot, output, updates, Collections.emptyMap());
        }
        return requested;
    }

    /** 新序列只能使用文稿已经持有的内部幻灯片关系。@author WangYunL */
    private void checkShowPages(PresentationPlaybackScope scope, PresentationCustomSequence sequence) throws OpenXML4JException {
        for (Integer page : sequence.pages) {
            PackageRelationship relation = owner.getRelationship(scope.slideRelationship(page));
            boolean internal = relation != null && relation.getTargetMode() == TargetMode.INTERNAL;
            boolean slide = internal && relation.getRelationshipType().endsWith(SLIDE_RELATION);
            if (!slide || owner.getRelatedPart(relation) == null) {
                throw PresentationCustomSequence.invalid("自定义放映包含无法读取的幻灯片");
            }
        }
    }

    private Element newRoot() {
        Document document = XMLHelper.newDocumentBuilder().newDocument();
        Element parent = document.createElementNS(strict ? STRICT_NAMESPACE : NAMESPACE, "p:" + ROOT);
        document.appendChild(parent);
        return parent;
    }

    /** 缺属性部件时只补演示入口关系及内容类型声明。@author WangYunL */
    private void writeNewProperties(Path snapshot, Path output, Document document, Map<String, Document> updates)
        throws IOException, OpenXML4JException {
        String pattern = "/ppt/presProps#.xml";
        PackagePartName name = PackagingURIHelper.createPartName(pattern.replace("#", Integer.toString(source.getUnusedPartIndex(pattern))));
        String relationshipName = entryName(PackagingURIHelper.getRelationshipPartName(owner.getPartName()));
        Map<String, Document> added = new LinkedHashMap<>(2);
        try (ZipFile zip = new ZipFile(snapshot.toFile())) {
            Document contentTypes = readEntry(zip, zip.getEntry(TYPES));
            Element types = contentTypes.getDocumentElement();
            Element override = contentTypes.createElementNS(types.getNamespaceURI(), "Override");
            override.setAttribute("PartName", name.getName());
            override.setAttribute("ContentType", TYPE);
            types.appendChild(override);
            updates.put(TYPES, contentTypes);
            ZipEntry original = zip.getEntry(relationshipName);
            Document relationships = original == null ? XMLHelper.newDocumentBuilder().newDocument() : readEntry(zip, original);
            if (original == null) {
                relationships.appendChild(relationships.createElementNS(REL_NS, "Relationships"));
                added.put(relationshipName, relationships);
            } else {
                updates.put(relationshipName, relationships);
            }
            addRelationship(relationships, name);
        }
        added.put(entryName(name), document);
        PresentationSlideCopyPackage.save(snapshot, output, updates, added);
    }

    private void addRelationship(Document relationships, PackagePartName name) {
        Element relation = relationships.createElementNS(REL_NS, "Relationship");
        relation.setAttribute("Id", "rId" + UUID.randomUUID().toString().replace("-", ""));
        relation.setAttribute("Type", strict ? PresentationShowSettings.STRICT : PresentationShowSettings.TRANSITIONAL);
        relation.setAttribute("Target", name.getName());
        relationships.getDocumentElement().appendChild(relation);
    }

    private static Document readEntry(ZipFile zip, ZipEntry entry) throws IOException {
        if (entry == null) {
            throw new IOException("PPTX 缺少内容类型声明");
        }
        try (InputStream input = zip.getInputStream(entry)) {
            return XMLHelper.newDocumentBuilder().parse(input);
        } catch (SAXException failure) {
            throw new IOException("PPTX 部件声明无法读取", failure);
        }
    }

    private static String entryName(PackagePartName name) {
        return name.getName().substring(1);
    }

    /** 界面只允许修改这四个独立开关。@author WangYunL */
    enum PlaybackOptions {
        /** 循环放映。 */
        LOOP("loop", false),
        /** 使用已保存的换片计时。 */
        TIMINGS("useTimings", true),
        /** 放映旁白。 */
        NARRATION("showNarration", false),
        /** 放映动画。 */
        ANIMATION("showAnimation", true);

        final String attribute;
        final boolean fallback;

        PlaybackOptions(String attribute, boolean fallback) {
            this.attribute = attribute;
            this.fallback = fallback;
        }
    }
}
