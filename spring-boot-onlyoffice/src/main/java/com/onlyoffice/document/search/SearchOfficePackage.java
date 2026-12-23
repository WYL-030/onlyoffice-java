package com.onlyoffice.document.search;

import java.io.Closeable;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

/** 流式读取受限的 Office XML 部件，关系仅解析本包内的目标。@author WangYunL */
final class SearchOfficePackage implements Closeable {
    private static final long MAX_PART_BYTES = 8 * 1024L * 1024;
    private static final long MAX_PACKAGE_XML_BYTES = 32 * 1024L * 1024;
    private static final int MIN_PART_PATH = 2;
    private final ZipFile zip;
    private final XMLInputFactory xml = XMLInputFactory.newFactory();
    private long bytesRead;

    SearchOfficePackage(Path path) throws IOException {
        xml.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        xml.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        xml.setXMLResolver((publicId, systemId, baseUri, namespace) -> {
            throw new XMLStreamException("Office 文档中的外部 XML 引用不可读取");
        });
        zip = new ZipFile(path.toFile());
    }

    <T> T required(String path, PartReader<T> function) throws IOException, XMLStreamException {
        ZipEntry entry = zip.getEntry(path);
        if (entry == null) {
            throw new IOException("Office 文档缺少必要部件");
        }
        long size = entry.getSize();
        if (size < 0 || size > MAX_PART_BYTES || size > MAX_PACKAGE_XML_BYTES - bytesRead) {
            throw new SearchLimitException();
        }
        bytesRead += size;
        try (InputStream content = new SizedPart(zip.getInputStream(entry), size)) {
            XMLStreamReader reader = xml.createXMLStreamReader(content);
            try {
                return function.read(reader);
            } finally {
                reader.close();
            }
        }
    }

    boolean contains(String part) {
        return zip.getEntry(part) != null;
    }

    /** 根据相对关系找实际工作表与幻灯片，跳过所有外部目标。@author WangYunL */
    Map<String, String> relationships(String owner) throws IOException, XMLStreamException {
        int lastSlash = owner.lastIndexOf('/');
        String path = owner.substring(0, lastSlash + 1) + "_rels/" + owner.substring(lastSlash + 1) + ".rels";
        return required(path, reader -> {
            Map<String, String> targets = new HashMap<>(16);
            while (reader.hasNext()) {
                if (reader.next() != XMLStreamReader.START_ELEMENT || !"Relationship".equals(reader.getLocalName())
                    || "External".equalsIgnoreCase(value(reader, "TargetMode"))) {
                    continue;
                }
                String target = partTarget(owner, value(reader, "Target"));
                if (target != null) {
                    targets.put(value(reader, "Id"), target);
                }
            }
            return targets;
        });
    }

    private static String partTarget(String owner, String value) {
        try {
            URI part = URI.create("/" + owner).resolve(value).normalize();
            String path = part.getPath();
            if (part.isAbsolute() || part.getAuthority() != null || path == null || path.length() < MIN_PART_PATH
                || part.getQuery() != null || part.getFragment() != null || path.indexOf('\\') >= 0) {
                return null;
            }
            return path.substring(1);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    static String value(XMLStreamReader reader, String attribute) {
        String value = reader.getAttributeValue(null, attribute);
        return value == null ? "" : value;
    }

    static String relationshipId(XMLStreamReader reader) {
        for (int index = 0; index < reader.getAttributeCount(); index++) {
            String namespace = reader.getAttributeNamespace(index);
            if ("id".equals(reader.getAttributeLocalName(index)) && namespace != null && namespace.endsWith("/relationships")) {
                return reader.getAttributeValue(index);
            }
        }
        return "";
    }

    @Override
    public void close() throws IOException {
        zip.close();
    }

    /** 在 XML 源流有效期内读取一个部件。@author WangYunL */
    @FunctionalInterface
    interface PartReader<T> {
        /**
         * 读取经过大小校验的当前 XML 部件。
         * @param reader XML 部件读取器
         * @return 提取结果
         * @throws XMLStreamException XML 结构无效
         * @throws IOException 读取失败
         */
        T read(XMLStreamReader reader) throws XMLStreamException, IOException;
    }

    /** 资源限额触发时保留已读范围，并提示覆盖有限。@author WangYunL */
    static final class SearchLimitException extends IOException {
        private static final long serialVersionUID = 1L;
    }

    /** 同时约束 XML 的实际解压量和 ZIP 目录记录的解压量。@author WangYunL */
    private static final class SizedPart extends FilterInputStream {
        private long remaining;

        SizedPart(InputStream stream, long size) {
            super(stream);
            this.remaining = size;
        }

        @Override
        public int read() throws IOException {
            int result = super.read();
            if (result != -1) {
                consume(1);
            }
            return result;
        }

        @Override
        public int read(byte[] bytes, int offset, int length) throws IOException {
            int count = super.read(bytes, offset, (int) Math.min(length, remaining + 1));
            if (count > 0) {
                consume(count);
            }
            return count;
        }

        private void consume(int count) throws SearchLimitException {
            remaining -= count;
            if (remaining < 0) {
                throw new SearchLimitException();
            }
        }
    }
}
