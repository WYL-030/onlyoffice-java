package com.onlyoffice.document.search;

import org.apache.poi.util.XMLHelper;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** 核对 EPUB 容器、包文档入口及可处理的展开量，不读取外部地址。@author WangYunL */
public final class EpubPackageValidation {
    private static final String MIME = "application/epub+zip";
    private static final String CONTAINER = "urn:oasis:names:tc:opendocument:xmlns:container";
    static final String OPF = "http://www.idpf.org/2007/opf";
    private static final String PACKAGE_TYPE = "application/oebps-package+xml";
    private static final String CONTAINER_ROOT = "container";
    private static final char BACKSLASH = 92;
    private static final char COLON = ':';
    private static final String PATH_SEPARATOR = "/";
    private static final int MAX_ENTRIES = 4096;
    private static final long MAX_BYTES = 256L * 1024 * 1024;
    private static final int MAX_XML = 1024 * 1024;
    private static final int BUFFER = 8192;

    private EpubPackageValidation() {
    }

    public static void validate(Path path) throws IOException {
        try (ZipFile zip = new ZipFile(path.toFile())) {
            readBook(zip);
        }
    }

    /** 电子书处理共用经过容器校验的包文档与其路径。@author WangYunL */
    static Book readBook(ZipFile zip) throws IOException {
        try {
            validateSizes(zip);
            ZipEntry type = zip.getEntry("mimetype");
            if (type == null || type.getSize() != MIME.length()) {
                throw invalid();
            }
            try (InputStream input = zip.getInputStream(type)) {
                for (byte expected : MIME.getBytes(StandardCharsets.US_ASCII)) {
                    if (input.read() != expected) {
                        throw invalid();
                    }
                }
                if (input.read() != -1) {
                    throw invalid();
                }
            }
            Element manifest = xml(zip, "META-INF/container.xml");
            if (!CONTAINER.equals(manifest.getNamespaceURI()) || !CONTAINER_ROOT.equals(manifest.getLocalName())) {
                throw invalid();
            }
            NodeList roots = manifest.getElementsByTagNameNS(CONTAINER, "rootfile");
            for (int index = 0; index < roots.getLength(); index++) {
                Element root = (Element) roots.item(index);
                String name = root.getAttribute("full-path");
                if (PACKAGE_TYPE.equals(root.getAttribute("media-type")) && safePath(name)) {
                    Element book = xml(zip, name);
                    if (isBook(book)) {
                        return new Book(name, book);
                    }
                    throw invalid();
                }
            }
            throw invalid();
        } catch (SAXException invalidXml) {
            throw invalid();
        }
    }

    /** 可选描述部件遵守与包文档相同的安全 XML 解析规则。@author WangYunL */
    static Element descriptor(ZipFile zip, String name) throws IOException {
        try {
            return xml(zip, name);
        } catch (SAXException invalidXml) {
            throw invalid();
        }
    }

    /** 核对可用于后续阅读的清单及阅读顺序。@author WangYunL */
    private static boolean isBook(Element book) {
        boolean packageRoot = OPF.equals(book.getNamespaceURI()) && "package".equals(book.getLocalName());
        return packageRoot && book.getElementsByTagNameNS(OPF, "manifest").getLength() == 1
            && book.getElementsByTagNameNS(OPF, "itemref").getLength() > 0;
    }

    private static void validateSizes(ZipFile zip) throws IOException {
        if (zip.size() > MAX_ENTRIES) {
            throw invalid();
        }
        Set<String> seen = new HashSet<>(zip.size());
        long left = MAX_BYTES;
        Enumeration<? extends ZipEntry> entries = zip.entries();
        while (entries.hasMoreElements()) {
            ZipEntry entry = entries.nextElement();
            long size = entry.getSize();
            if (!seen.add(entry.getName()) || size < 0 || size > left) {
                throw invalid();
            }
            left -= size;
        }
    }

    static boolean safePath(String path) {
        if (path.indexOf(BACKSLASH) >= 0 || path.indexOf(COLON) >= 0 || path.codePoints().anyMatch(Character::isISOControl)) {
            return false;
        }
        for (String segment : path.split(PATH_SEPARATOR, -1)) {
            if (segment.isEmpty() || ".".equals(segment) || "..".equals(segment)) {
                return false;
            }
        }
        return true;
    }

    private static Element xml(ZipFile zip, String name) throws IOException, SAXException {
        ZipEntry entry = zip.getEntry(name);
        if (entry == null || entry.isDirectory() || entry.getSize() > MAX_XML) {
            throw invalid();
        }
        try (InputStream input = zip.getInputStream(entry)) {
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            byte[] buffer = new byte[BUFFER];
            int size;
            while ((size = input.read(buffer)) != -1) {
                if (data.size() + size > MAX_XML) {
                    throw invalid();
                }
                data.write(buffer, 0, size);
            }
            return XMLHelper.newDocumentBuilder().parse(new ByteArrayInputStream(data.toByteArray())).getDocumentElement();
        }
    }

    private static IOException invalid() {
        return new IOException("EPUB 容器或包文档无效，或超出可处理的大小");
    }

    /** 检索阶段以原包文档所在位置解析章节的相对引用。@author WangYunL */
    static final class Book {
        final String path;
        final Element document;

        private Book(String path, Element document) {
            this.path = path;
            this.document = document;
        }
    }
}
