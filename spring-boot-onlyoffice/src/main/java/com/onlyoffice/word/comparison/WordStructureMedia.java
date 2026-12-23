package com.onlyoffice.word.comparison;

import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipFile;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

/** 按图片实际内容识别相同媒体，关系编号和包内文件名仅用于本侧取件。@author WangYunL */
final class WordStructureMedia {
    private static final String REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    private static final String STRICT_REL = "http://purl.oclc.org/ooxml/officeDocument/relationships";
    private static final String DRAWING = "http://schemas.openxmlformats.org/drawingml/2006/main";
    private static final String STRICT_DRAWING = "http://purl.oclc.org/ooxml/drawingml/main";
    private static final String VML = "urn:schemas-microsoft-com:vml";
    private static final String SVG = "http://schemas.microsoft.com/office/drawing/2016/SVG/main";
    private static final String EXTERNAL = "External";
    private static final String TARGET_MODE = "TargetMode";
    private static final String ROOT = "/";
    private static final int INITIAL_CAPACITY = 16;
    private static final int BUFFER = 16384;
    private static final long MAX_MEDIA_BYTES = 256L * 1024L * 1024L;
    private final ZipFile archive;
    private final Map<String, String> cache = new HashMap<>(INITIAL_CAPACITY);
    private long bytes;

    WordStructureMedia(ZipFile archive) {
        this.archive = archive;
    }

    /** 只读取当前部件的图片关系；链接目标始终作为字符串处理，不进行外部请求。@author WangYunL */
    static Map<String, Element> relationships(Document relationships) {
        Map<String, Element> result = new HashMap<>(INITIAL_CAPACITY);
        if (relationships != null) {
            for (Node n = relationships.getDocumentElement().getFirstChild(); n != null; n = n.getNextSibling()) {
                if (n instanceof Element) {
                    Element e = (Element) n;
                    if (e.getAttribute("Type").endsWith("/image")) {
                        result.put(e.getAttribute("Id"), e);
                    }
                }
            }
        }
        return result;
    }

    /** 返回当前图片的稳定签名；SVG 及其兼容位图属于同一个对象。@author WangYunL */
    Source image(Element e, String part, Map<String, Element> relationships) throws IOException {
        String ns = e.getNamespaceURI();
        boolean bitmap = (DRAWING.equals(ns) || STRICT_DRAWING.equals(ns)) && "blip".equals(e.getLocalName());
        boolean legacy = VML.equals(ns) && "imagedata".equals(e.getLocalName());
        if (!bitmap && !legacy) {
            return null;
        }
        String id = attribute(e, legacy ? "id" : "embed");
        if (id.isEmpty()) {
            id = attribute(e, "link");
        }
        if (id.isEmpty()) {
            return null;
        }
        Source image = resolve(part, relationships.get(id));
        Node svg = e.getElementsByTagNameNS(SVG, "svgBlip").item(0);
        if (svg != null) {
            String svgId = attribute((Element) svg, "embed");
            if (!svgId.isEmpty()) {
                // SVG 仍参与比较，手工对照使用现有的兼容位图。@author WangYunL
                String svgKey = resolve(part, relationships.get(svgId)).key;
                return new Source(image.key + "+" + svgKey, image.zipEntry, true);
            }
        }
        return image;
    }

    private static String attribute(Element e, String name) {
        String value = e.getAttributeNS(REL, name);
        return value.isEmpty() ? e.getAttributeNS(STRICT_REL, name) : value;
    }

    private Source resolve(String part, Element relationship) throws IOException {
        if (relationship == null) {
            throw new IOException("文档含有无法解析的图片引用");
        }
        String target = relationship.getAttribute("Target");
        if (EXTERNAL.equals(relationship.getAttribute(TARGET_MODE))) {
            return new Source("link:" + target, null);
        }
        try {
            URI uri = new URI(ROOT + part).resolve(target.replace(" ", "%20")).normalize();
            String path = uri.getPath();
            if (uri.isAbsolute() || uri.getAuthority() != null || path == null || !path.startsWith(ROOT)) {
                throw new IOException("图片部件路径无效");
            }
            ZipArchiveEntry entry = archive.getEntry(uri.getRawPath().substring(1));
            if (entry == null) {
                entry = archive.getEntry(path.substring(1));
            }
            if (entry == null || entry.isDirectory()) {
                throw new IOException("文档缺少已引用的图片部件");
            }
            return new Source(digest(entry), entry.getName());
        } catch (IllegalArgumentException | URISyntaxException ex) {
            throw new IOException("图片部件引用无效", ex);
        }
    }

    private String digest(ZipArchiveEntry entry) throws IOException {
        String cached = cache.get(entry.getName());
        if (cached != null) {
            return cached;
        }
        if (entry.getSize() > MAX_MEDIA_BYTES - bytes) {
            throw MarkedDocxPair.tooLarge();
        }
        MessageDigest sha;
        try {
            sha = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("缺少 SHA-256 算法", ex);
        }
        try (InputStream stream = archive.getInputStream(entry)) {
            byte[] buffer = new byte[BUFFER];
            int length;
            while ((length = stream.read(buffer)) >= 0) {
                bytes += length;
                if (bytes > MAX_MEDIA_BYTES) {
                    throw MarkedDocxPair.tooLarge();
                }
                sha.update(buffer, 0, length);
            }
        }
        String signature = Base64.getEncoder().encodeToString(sha.digest());
        cache.put(entry.getName(), signature);
        return signature;
    }

    /** 签名用于比较，已解析的内部条目仅供同侧快照按需取件。@author WangYunL */
    static final class Source {
        final String key;
        final String zipEntry;
        final boolean fallback;

        Source(String key, String zipEntry) {
            this(key, zipEntry, false);
        }

        Source(String key, String zipEntry, boolean fallback) {
            this.key = key;
            this.zipEntry = zipEntry;
            this.fallback = fallback;
        }
    }
}
