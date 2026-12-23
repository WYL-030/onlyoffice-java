package com.onlyoffice.word.copy;

import com.onlyoffice.presentation.slide.PresentationMediaDependencies;
import com.onlyoffice.word.comparison.MarkedDocxPair;
import com.onlyoffice.word.xml.WordMarkPart;

import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.util.XMLHelper;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 只改写含外链的 Word 内容部件和不再使用的超链接关系。@author WangYunL */
final class WordExternalLinkPackage {
    private static final String CONTENT_TYPES = "[Content_Types].xml";
    private static final String EXTERNAL = "External";
    private static final String HYPERLINK = "/hyperlink";
    private static final String DRAWING = "http://schemas.openxmlformats.org/drawingml/2006/main";
    private static final String STRICT_DRAWING = "http://purl.oclc.org/ooxml/drawingml/main";
    private static final String REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    private static final String STRICT_REL = "http://purl.oclc.org/ooxml/officeDocument/relationships";
    private static final String ALL_ELEMENTS = "*";
    private static final String MAIN_TYPE = "application/vnd.openxmlformats-officedocument.wordprocessingml.";
    private static final long MAX_XML_PART = 8L * 1024 * 1024;
    private static final long MAX_XML_TOTAL = 32L * 1024 * 1024;
    private static final Set<String> STORIES = new HashSet<>(Arrays.asList("document.main+xml", "header+xml", "footer+xml",
        "footnotes+xml", "endnotes+xml", "comments+xml", "glossary+xml", "glossaryDocument+xml"));
    private final Map<String, Document> changes = new HashMap<>(16);
    private long xmlBytes;

    static int write(Path source, Path target) throws IOException {
        try (ZipSecureFile original = new ZipSecureFile(source.toFile())) {
            WordExternalLinkPackage rewrite = new WordExternalLinkPackage();
            int links = rewrite.inspect(original);
            if (links > 0) {
                WordXmlPartCopy.write(original, target, rewrite.changes);
            }
            return links;
        }
    }

    private int inspect(ZipSecureFile original) throws IOException {
        WordXmlPartCopy.requireUnsigned(original);
        Set<String> stories = new LinkedHashSet<>();
        stories.add("word/document.xml");
        for (Element override : children(read(original, CONTENT_TYPES))) {
            String type = override.getAttribute("ContentType");
            if (type.startsWith(MAIN_TYPE) && STORIES.contains(type.substring(MAIN_TYPE.length()))) {
                String name = URI.create(override.getAttribute("PartName")).getPath();
                if (name != null && name.startsWith("/")) {
                    stories.add(name.substring(1));
                }
            }
        }
        int removed = 0;
        for (String path : stories) {
            removed += inspectStory(original, path);
        }
        return removed;
    }

    private int inspectStory(ZipSecureFile original, String path) throws IOException {
        Document story = read(original, path);
        if (story == null) {
            throw new IOException("DOCX 缺少正文或其他内容部件");
        }
        int count = WordExternalLinkFields.unlink(story.getDocumentElement());
        int slash = path.lastIndexOf('/') + 1;
        String relsPath = path.substring(0, slash) + "_rels/" + path.substring(slash) + ".rels";
        Document rels = read(original, relsPath);
        Map<String, Element> links = externalLinks(rels);
        Set<String> unlinked = new HashSet<>();
        for (Element item : clickable(story)) {
            String reference = PresentationMediaDependencies.relationship(item, "id");
            if (links.containsKey(reference)) {
                if (isWordLink(item)) {
                    WordExternalLinkFields.unwrap(item);
                } else {
                    item.getParentNode().removeChild(item);
                }
                unlinked.add(reference);
                count++;
            }
        }
        if (count > 0) {
            changes.put(path, story);
            removeStillReferenced(story, unlinked);
            if (!unlinked.isEmpty()) {
                unlinked.forEach(id -> rels.getDocumentElement().removeChild(links.get(id)));
                changes.put(relsPath, rels);
            }
        }
        return count;
    }

    private static Map<String, Element> externalLinks(Document relationships) {
        Map<String, Element> links = new HashMap<>(16);
        for (Element relation : children(relationships)) {
            if (EXTERNAL.equals(relation.getAttribute("TargetMode")) && relation.getAttribute("Type").endsWith(HYPERLINK)) {
                links.put(relation.getAttribute("Id"), relation);
            }
        }
        return links;
    }

    private static List<Element> clickable(Document story) {
        List<Element> labels = new ArrayList<>();
        NodeList elements = story.getElementsByTagNameNS(ALL_ELEMENTS, ALL_ELEMENTS);
        for (int index = 0; index < elements.getLength(); index++) {
            Element item = (Element) elements.item(index);
            if (isWordLink(item) || isDrawingLink(item)) {
                labels.add(item);
            }
        }
        return labels;
    }

    private static boolean isWordLink(Element item) {
        return "hyperlink".equals(WordMarkPart.wordName(item));
    }

    private static boolean isDrawingLink(Element item) {
        String namespace = item.getNamespaceURI();
        String tag = item.getLocalName();
        boolean drawing = DRAWING.equals(namespace) || STRICT_DRAWING.equals(namespace);
        boolean link = "hlinkClick".equals(tag) || "hlinkHover".equals(tag);
        return drawing && link;
    }

    /** 仅移除已取消且再也没有被其他结构引用的关系。@author WangYunL */
    private static void removeStillReferenced(Document story, Set<String> ids) {
        NodeList nodes = story.getElementsByTagNameNS(ALL_ELEMENTS, ALL_ELEMENTS);
        for (int index = 0; index < nodes.getLength() && !ids.isEmpty(); index++) {
            NamedNodeMap attributes = nodes.item(index).getAttributes();
            for (int item = 0; item < attributes.getLength(); item++) {
                Node attr = attributes.item(item);
                if (REL.equals(attr.getNamespaceURI()) || STRICT_REL.equals(attr.getNamespaceURI())) {
                    ids.remove(attr.getNodeValue());
                }
            }
        }
    }

    private static List<Element> children(Document document) {
        List<Element> items = new ArrayList<>();
        if (document != null) {
            for (Node child = document.getDocumentElement().getFirstChild(); child != null; child = child.getNextSibling()) {
                if (child instanceof Element) {
                    items.add((Element) child);
                }
            }
        }
        return items;
    }

    private Document read(ZipSecureFile source, String path) throws IOException {
        ZipArchiveEntry entry = source.getEntry(path);
        if (entry == null || entry.isDirectory()) {
            return null;
        }
        long size = entry.getSize();
        if (size < 0 || size > MAX_XML_PART || size > MAX_XML_TOTAL - xmlBytes) {
            throw MarkedDocxPair.tooLarge();
        }
        xmlBytes += size;
        try (InputStream input = source.getInputStream(entry)) {
            return XMLHelper.newDocumentBuilder().parse(input).getDocumentElement().getOwnerDocument();
        } catch (SAXException invalid) {
            throw new IOException("无法读取 DOCX 内容部件", invalid);
        }
    }

}
