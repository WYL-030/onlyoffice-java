package com.onlyoffice.document.search;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** 只读取 EPUB 默认阅读顺序内的本地章节正文。@author WangYunL */
final class EpubSearchText {
    private static final String ENCRYPTION = "META-INF/encryption.xml";
    private static final String XML_ENCRYPTION = "http://www.w3.org/2001/04/xmlenc#";
    private static final String ROOT = "/";
    private static final int MAX_CHAPTERS = 300;
    private static final int MAX_CHAPTER_BYTES = 2 * 1024 * 1024;
    private static final int MAX_TOTAL_BYTES = 16 * 1024 * 1024;
    private static final int BUFFER = 8192;
    private static final int MAX_TITLE = 80;

    private EpubSearchText() {
    }

    static void read(Path source, SearchableDocumentText text) throws IOException {
        try (ZipFile zip = new ZipFile(source.toFile())) {
            EpubPackageValidation.Book book = EpubPackageValidation.readBook(zip);
            Map<String, String> manifest = manifest(book);
            Set<String> encrypted = encryptedParts(zip);
            NodeList spine = book.document.getElementsByTagNameNS(EpubPackageValidation.OPF, "itemref");
            extract(zip, text, manifest, encrypted, spine);
        }
    }

    private static Map<String, String> manifest(EpubPackageValidation.Book book) {
        NodeList items = book.document.getElementsByTagNameNS(EpubPackageValidation.OPF, "item");
        Map<String, String> parts = new HashMap<>(items.getLength());
        for (int index = 0; index < items.getLength(); index++) {
            Element item = (Element) items.item(index);
            String type = item.getAttribute("media-type");
            if ("application/xhtml+xml".equals(type) || "text/html".equals(type)) {
                String path = resolve(book.path, item.getAttribute("href"));
                if (path != null) {
                    parts.putIfAbsent(item.getAttribute("id"), path);
                }
            }
        }
        return parts;
    }

    private static Set<String> encryptedParts(ZipFile zip) throws IOException {
        Set<String> result = new HashSet<>();
        if (zip.getEntry(ENCRYPTION) != null) {
            Element encryption = EpubPackageValidation.descriptor(zip, ENCRYPTION);
            NodeList refs = encryption.getElementsByTagNameNS(XML_ENCRYPTION, "CipherReference");
            for (int index = 0; index < refs.getLength(); index++) {
                String path = resolve("", ((Element) refs.item(index)).getAttribute("URI"));
                if (path != null) {
                    result.add(path);
                }
            }
        }
        return result;
    }

    private static void extract(ZipFile zip, SearchableDocumentText text, Map<String, String> manifest,
                                Set<String> encrypted, NodeList spine) throws IOException {
        int bytes = 0;
        boolean skipped = spine.getLength() > MAX_CHAPTERS;
        int count = Math.min(spine.getLength(), MAX_CHAPTERS);
        for (int index = 0; index < count && !text.partial; index++) {
            Element item = (Element) spine.item(index);
            if ("no".equals(item.getAttribute("linear"))) {
                continue;
            }
            String path = manifest.get(item.getAttribute("idref"));
            ZipEntry entry = path == null || encrypted.contains(path) ? null : zip.getEntry(path);
            int budget = Math.min(MAX_CHAPTER_BYTES, MAX_TOTAL_BYTES - bytes);
            if (entry == null || entry.isDirectory() || entry.getSize() < 0 || entry.getSize() > budget) {
                skipped = true;
                continue;
            }
            try {
                byte[] chapter = readChapter(zip, entry, budget);
                bytes += chapter.length;
                add(chapter, index + 1, text);
            } catch (IOException malformedChapter) {
                // 某章读取失败时仍检索其他章节，已分配的读取额度计入本批。@author WangYunL
                bytes += budget;
                skipped = true;
            }
        }
        text.partial |= skipped;
    }

    private static byte[] readChapter(ZipFile zip, ZipEntry entry, int budget) throws IOException {
        try (InputStream input = zip.getInputStream(entry)) {
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            byte[] buffer = new byte[BUFFER];
            int read;
            while ((read = input.read(buffer)) != -1) {
                if (data.size() + read > budget) {
                    throw new SearchOfficePackage.SearchLimitException();
                }
                data.write(buffer, 0, read);
            }
            return data.toByteArray();
        }
    }

    private static void add(byte[] chapter, int number, SearchableDocumentText text) throws IOException {
        Document html = Jsoup.parse(new ByteArrayInputStream(chapter), null, "");
        html.select("script,style,noscript,template,iframe,nav,[hidden]").remove();
        org.jsoup.nodes.Element heading = html.body().selectFirst("h1,h2,h3,h4,h5,h6");
        String title = SearchableDocumentText.normalize(heading == null ? html.title() : heading.text());
        if (title.codePointCount(0, title.length()) > MAX_TITLE) {
            title = title.substring(0, title.offsetByCodePoints(0, MAX_TITLE)) + "…";
        }
        String location = "阅读顺序第 " + number + " 章" + (title.isEmpty() ? "" : " · " + title);
        text.add(html.body().text(), location, 0);
    }

    /** 只解析包内相对位置，规范化后仍限制在容器条目中。@author WangYunL */
    private static String resolve(String owner, String value) {
        if (value.isEmpty()) {
            return null;
        }
        try {
            URI href = new URI(value);
            boolean external = href.isAbsolute() || href.getRawAuthority() != null || href.getRawQuery() != null;
            if (external || href.getRawPath() == null || href.getRawPath().isEmpty()) {
                return null;
            }
            String resolved = new URI(null, null, ROOT + owner, null).resolve(href).normalize().getPath();
            if (resolved == null || !resolved.startsWith(ROOT)) {
                return null;
            }
            String path = resolved.substring(1);
            return !path.equals(owner) && EpubPackageValidation.safePath(path) ? path : null;
        } catch (URISyntaxException invalid) {
            return null;
        }
    }
}
