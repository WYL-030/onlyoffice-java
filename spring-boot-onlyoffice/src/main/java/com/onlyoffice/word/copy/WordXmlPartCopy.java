package com.onlyoffice.word.copy;

import com.onlyoffice.word.xml.WordInspectionXml;

import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.util.XMLHelper;
import org.springframework.http.HttpStatus;
import org.springframework.util.StreamUtils;
import org.springframework.web.server.ResponseStatusException;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.xml.transform.TransformerException;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;

/** Word 部件副本只替换已改动的 XML，其他资源按原字节复制。@author WangYunL */
final class WordXmlPartCopy {
    private static final String SIGNATURE_REL = "/digital-signature/origin";

    private WordXmlPartCopy() {
    }

    static void requireUnsigned(ZipSecureFile original) throws IOException {
        Document relationships = WordInspectionXml.xml(original, "_rels/.rels");
        if (relationships == null) {
            return;
        }
        for (Node node = relationships.getDocumentElement().getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element && ((Element) node).getAttribute("Type").endsWith(SIGNATURE_REL)) {
                throw signed();
            }
        }
    }

    static void write(ZipSecureFile original, Path target, Map<String, Document> changes) throws IOException {
        Set<String> remaining = new HashSet<>(changes.keySet());
        try (ZipOutputStream output = new ZipOutputStream(Files.newOutputStream(target))) {
            Enumeration<ZipArchiveEntry> entries = original.getEntries();
            while (entries.hasMoreElements()) {
                ZipArchiveEntry entry = entries.nextElement();
                if (entry.getName().startsWith("_xmlsignatures/")) {
                    throw signed();
                }
                output.putNextEntry(new ZipEntry(entry.getName()));
                Document changed = changes.get(entry.getName());
                if (changed != null) {
                    XMLHelper.newTransformer().transform(new DOMSource(changed), new StreamResult(output));
                    remaining.remove(entry.getName());
                } else if (!entry.isDirectory()) {
                    try (InputStream content = original.getInputStream(entry)) {
                        StreamUtils.copy(content, output);
                    }
                }
                output.closeEntry();
            }
        } catch (TransformerException failure) {
            throw new IOException("无法写出 Word 副本", failure);
        }
        if (!remaining.isEmpty()) {
            throw new IOException("DOCX 缺少待改写的部件");
        }
    }

    private static ResponseStatusException signed() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "DOCX 含数字签名，请使用未签名的文件生成副本");
    }
}
