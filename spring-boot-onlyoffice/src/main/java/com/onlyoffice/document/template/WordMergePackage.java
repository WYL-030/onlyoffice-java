package com.onlyoffice.document.template;

import com.onlyoffice.document.comparison.ComparisonDocxPackage;

import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream;
import org.apache.commons.compress.archivers.zip.ZipFile;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.w3c.dom.Document;
import org.xml.sax.SAXException;

import java.io.ByteArrayInputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;

/** 只重写含占位符的 Word 文本部件，其他压缩条目原样复制。@author WangYunL */
final class WordMergePackage implements Closeable {
    private static final String BODY = "word/document.xml";
    private static final Pattern TEXT_PART = Pattern.compile("word/(?:header[0-9]+|footer[0-9]+|footnotes|endnotes)\\.xml");
    private static final long MAX_PART = 8 * 1024L * 1024;
    private static final long MAX_TOTAL_XML = 24 * 1024L * 1024;
    private static final int MAX_ENTRIES = 4096;
    private static final int MAX_FIELDS = 32;
    private static final int MAX_OCCURRENCES = 4000;
    private final ZipFile source;
    private final Map<String, Document> parts = new LinkedHashMap<>();
    private final Set<String> fields = new LinkedHashSet<>();

    WordMergePackage(Path path) throws IOException {
        ComparisonDocxPackage.requireSource(path);
        source = new ZipFile(path.toFile());
        try {
            readStories();
        } catch (IOException | RuntimeException failure) {
            source.close();
            throw failure;
        }
    }

    List<String> fields() {
        return new ArrayList<>(fields);
    }

    private void readStories() throws IOException {
        long size = 0;
        int occurrences = 0;
        Set<String> names = new HashSet<>();
        Enumeration<ZipArchiveEntry> entries = source.getEntries();
        while (entries.hasMoreElements()) {
            ZipArchiveEntry entry = entries.nextElement();
            String name = entry.getName();
            if (!names.add(name)) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Word 模板包含重名部件");
            }
            if (names.size() > MAX_ENTRIES) {
                throw tooLarge();
            }
            String normalized = name.toLowerCase(Locale.ROOT);
            if (normalized.startsWith("_xmlsignatures/") || normalized.endsWith("/vbaproject.bin")) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "请选择无数字签名或宏的 Word 模板");
            }
            if (!BODY.equals(name) && !TEXT_PART.matcher(name).matches()) {
                continue;
            }
            size += entry.getSize();
            if (entry.getSize() < 1 || entry.getSize() > MAX_PART || size > MAX_TOTAL_XML) {
                throw tooLarge();
            }
            Document part = readXml(entry);
            int matches = WordMergeText.inspect(part, fields);
            occurrences += matches;
            if (matches > 0) {
                parts.put(name, part);
            }
            if (fields.size() > MAX_FIELDS || occurrences > MAX_OCCURRENCES) {
                throw tooLarge();
            }
        }
    }

    void write(Path target, Map<String, String> values) throws IOException {
        try (ZipArchiveOutputStream output = new ZipArchiveOutputStream(target.toFile())) {
            source.copyRawEntries(output, entry -> !parts.containsKey(entry.getName()));
            for (Map.Entry<String, Document> part : parts.entrySet()) {
                Document document = (Document) part.getValue().cloneNode(true);
                WordMergeText.fill(document, values);
                ZipArchiveEntry entry = new ZipArchiveEntry(part.getKey());
                entry.setTime(source.getEntry(part.getKey()).getTime());
                output.putArchiveEntry(entry);
                writeXml(document, output);
                output.closeArchiveEntry();
            }
        }
    }

    private Document readXml(ZipArchiveEntry entry) throws IOException {
        byte[] body = new byte[(int) entry.getSize()];
        try (DataInputStream content = new DataInputStream(source.getInputStream(entry))) {
            content.readFully(body);
            if (content.read() != -1) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Word 模板部件长度无效");
            }
        }
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            return factory.newDocumentBuilder().parse(new ByteArrayInputStream(body));
        } catch (SAXException failure) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Word 模板文字结构无效", failure);
        } catch (ParserConfigurationException failure) {
            throw new IOException("无法读取 Word 模板的文本部件", failure);
        }
    }

    private static void writeXml(Document document, ZipArchiveOutputStream output) throws IOException {
        try {
            TransformerFactory factory = TransformerFactory.newInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            Transformer transformer = factory.newTransformer();
            transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
            transformer.transform(new DOMSource(document), new StreamResult(output));
        } catch (TransformerException failure) {
            throw new IOException("无法写入 Word 模板文本", failure);
        }
    }

    static ResponseStatusException tooLarge() {
        return new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "模板大小或占位符数量超过批量生成上限");
    }

    @Override
    public void close() throws IOException {
        source.close();
    }
}
