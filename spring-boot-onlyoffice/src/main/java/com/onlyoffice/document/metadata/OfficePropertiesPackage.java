package com.onlyoffice.document.metadata;

import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.util.XMLHelper;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.xml.transform.TransformerException;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;

/** 按内容类型检查 Office 属性部件，仅改写所选的属性节点。@author WangYunL */
final class OfficePropertiesPackage implements AutoCloseable {
    private static final String TYPES = "[Content_Types].xml";
    private static final String CONTENT_NS = "http://schemas.openxmlformats.org/package/2006/content-types";
    private static final String CORE = "http://schemas.openxmlformats.org/package/2006/metadata/core-properties";
    private static final String DC = "http://purl.org/dc/elements/1.1/";
    private static final String EXT = "http://schemas.openxmlformats.org/officeDocument/2006/extended-properties";
    private static final String EXT_STRICT = "http://purl.oclc.org/ooxml/officeDocument/extendedProperties";
    private static final String CORE_TYPE = "application/vnd.openxmlformats-package.core-properties+xml";
    private static final String EXT_TYPE = "application/vnd.openxmlformats-officedocument.extended-properties+xml";
    private static final String CUSTOM_TYPE = "application/vnd.openxmlformats-officedocument.custom-properties+xml";
    private static final long PART_LIMIT = 1024L * 1024;
    private static final int ENTRY_LIMIT = 4096;
    private final ZipSecureFile zip;
    private final Map<String, Element> properties = new LinkedHashMap<>();
    private final List<Entry> fields = new ArrayList<>();
    private final Set<String> modified = new HashSet<>(4);
    private final boolean collectCustom;
    private Element customProperties;
    private boolean signed;
    private int customCount;

    OfficePropertiesPackage(Path path) throws IOException {
        this(path, false);
    }

    /** 比较需要保留原始属性值及自定义属性结构，单文件检查仍沿用原有输出。@author WangYunL */
    OfficePropertiesPackage(Path path, boolean collectCustom) throws IOException {
        this.collectCustom = collectCustom;
        zip = new ZipSecureFile(path.toFile());
        boolean ready = false;
        try {
            scan();
            ready = true;
        } finally {
            if (!ready) {
                zip.close();
            }
        }
    }

    private void scan() throws IOException {
        Set<String> paths = new HashSet<>(128);
        Enumeration<ZipArchiveEntry> entries = zip.getEntries();
        while (entries.hasMoreElements()) {
            String name = entries.nextElement().getName();
            if (!paths.add(name) || paths.size() > ENTRY_LIMIT) {
                throw new IOException("Office 文件部件数量过多或路径重复");
            }
            signed |= name.startsWith("_xmlsignatures/");
        }
        Element manifest = xml(TYPES);
        if (!CONTENT_NS.equals(manifest.getNamespaceURI())) {
            throw new IOException("Office 内容类型清单无效");
        }
        NodeList defaults = manifest.getElementsByTagNameNS(CONTENT_NS, "Default");
        for (int index = 0; index < defaults.getLength(); index++) {
            signed |= signature((Element) defaults.item(index));
        }
        NodeList overrides = manifest.getElementsByTagNameNS(CONTENT_NS, "Override");
        Set<String> mapped = new HashSet<>(8);
        for (int index = 0; index < overrides.getLength(); index++) {
            Element node = (Element) overrides.item(index);
            String type = node.getAttribute("ContentType");
            signed |= signature(node);
            if (CORE_TYPE.equals(type) || EXT_TYPE.equals(type) || CUSTOM_TYPE.equals(type)) {
                String name = node.getAttribute("PartName");
                if (!name.startsWith("/") || !mapped.add(name)) {
                    throw new IOException("Office 属性部件路径异常");
                }
                inspect(name.substring(1), type);
            }
        }
    }

    private static boolean signature(Element node) {
        return node.getAttribute("ContentType").startsWith("application/vnd.openxmlformats-package.digital-signature");
    }

    private void inspect(String name, String type) throws IOException {
        Element root = xml(name);
        if (CUSTOM_TYPE.equals(type)) {
            NodeList items = root.getElementsByTagNameNS(root.getNamespaceURI(), "property");
            customCount += items.getLength();
            if (collectCustom) {
                if (customProperties != null) {
                    throw new IOException("同一 Office 文件包含多个自定义属性部件");
                }
                customProperties = root;
            }
            return;
        }
        String namespace = root.getNamespaceURI();
        boolean core = CORE_TYPE.equals(type) && CORE.equals(namespace);
        boolean extended = EXT_TYPE.equals(type) && (EXT.equals(namespace) || EXT_STRICT.equals(namespace));
        if (!core && !extended) {
            throw new IOException("Office 属性部件命名空间无效");
        }
        properties.put(name, root);
        for (Node item = root.getFirstChild(); item != null; item = item.getNextSibling()) {
            Field field = field(type, item);
            if (field != null) {
                String value = item.getTextContent();
                if (!value.trim().isEmpty()) {
                    fields.add(new Entry(field, value, collectCustom));
                }
            }
        }
    }

    private static Field field(String type, Node item) {
        if (!(item instanceof Element)) {
            return null;
        }
        String namespace = item.getNamespaceURI();
        for (Field candidate : Field.values()) {
            boolean canonical = candidate.namespace.equals(namespace);
            boolean strict = EXT.equals(candidate.namespace) && EXT_STRICT.equals(namespace);
            boolean matchesPart = candidate.type.equals(type) && (canonical || strict);
            if (matchesPart && candidate.key.equals(item.getLocalName())) {
                return candidate;
            }
        }
        return null;
    }

    private Element xml(String name) throws IOException {
        ZipArchiveEntry entry = zip.getEntry(name);
        if (entry == null || entry.getSize() < 1 || entry.getSize() > PART_LIMIT) {
            throw new IOException("Office 属性部件缺失或超过读取上限");
        }
        try (InputStream input = zip.getInputStream(entry)) {
            return XMLHelper.newDocumentBuilder().parse(input).getDocumentElement();
        } catch (SAXException failure) {
            throw new IOException("Office 属性 XML 无法读取", failure);
        }
    }

    Summary summary(String revision) {
        return new Summary(revision, signed, customCount, Collections.unmodifiableList(fields));
    }

    Element customProperties() {
        return customProperties;
    }

    /** 原样复制未变动的 ZIP 部件，保留正文、公式和关系结构。@author WangYunL */
    void clean(Path output, Set<String> selected) throws IOException {
        properties.forEach((part, root) -> {
            String type = CORE.equals(root.getNamespaceURI()) ? CORE_TYPE : EXT_TYPE;
            for (Node item = root.getFirstChild(); item != null;) {
                Node next = item.getNextSibling();
                Field field = field(type, item);
                if (field != null && selected.contains(field.key)) {
                    root.removeChild(item);
                    modified.add(part);
                }
                item = next;
            }
        });
        try (ZipArchiveOutputStream target = new ZipArchiveOutputStream(output.toFile())) {
            zip.copyRawEntries(target, source -> !modified.contains(source.getName()));
            for (String part : modified) {
                target.putArchiveEntry(new ZipArchiveEntry(part));
                XMLHelper.newTransformer().transform(new DOMSource(properties.get(part).getOwnerDocument()), new StreamResult(target));
                target.closeArchiveEntry();
            }
        } catch (TransformerException failure) {
            throw new IOException("Office 清理副本无法写入", failure);
        }
    }

    static boolean supported(String key) {
        for (Field field : Field.values()) {
            if (field.key.equals(key)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void close() throws IOException {
        zip.close();
    }

    /** 限定可操作的标准属性，不触碰自定义字段。@author WangYunL */
    enum Field {
        /** 最初创建者。 */
        CREATOR("creator", "作者", DC, CORE_TYPE, true),
        /** 最后修改人的文档属性。 */
        LAST_AUTHOR("lastModifiedBy", "最后修改者", CORE, CORE_TYPE, true),
        /** 文档单位。 */
        COMPANY("Company", "单位", EXT, EXT_TYPE, true),
        /** 文档管理者。 */
        MANAGER("Manager", "管理者", EXT, EXT_TYPE, true),
        /** 文档标题。 */
        TITLE("title", "标题", DC, CORE_TYPE, false),
        /** 文档主题。 */
        SUBJECT("subject", "主题", DC, CORE_TYPE, false),
        /** 文档说明。 */
        DESCRIPTION("description", "说明", DC, CORE_TYPE, false),
        /** 文档关键词。 */
        KEYWORDS("keywords", "关键词", CORE, CORE_TYPE, false),
        /** 文档类别。 */
        CATEGORY("category", "类别", CORE, CORE_TYPE, false);

        final String key;
        final String label;
        final String namespace;
        final String type;
        final boolean identity;

        Field(String key, String label, String namespace, String type, boolean identity) {
            this.key = key;
            this.label = label;
            this.namespace = namespace;
            this.type = type;
            this.identity = identity;
        }
    }

    /** 显示值有界，下载按整个节点精确删除。@author WangYunL */
    static final class Entry {
        public final String key;
        public final String label;
        public final String value;
        public final boolean identity;
        final String fullValue;

        Entry(Field field, String text, boolean retainFullValue) {
            key = field.key;
            label = field.label;
            fullValue = retainFullValue ? text : null;
            value = text.length() > 500 ? text.substring(0, Character.isHighSurrogate(text.charAt(499)) ? 499 : 500) + "…" : text;
            identity = field.identity;
        }
    }

    /** 用版本摘要关联检查与副本下载。@author WangYunL */
    static final class Summary {
        public final String revision;
        public final boolean signed;
        public final int customCount;
        public final List<Entry> fields;

        Summary(String revision, boolean signed, int customCount, List<Entry> fields) {
            this.revision = revision;
            this.signed = signed;
            this.customCount = customCount;
            this.fields = fields;
        }
    }
}
