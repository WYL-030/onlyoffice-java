package com.onlyoffice.editor.history;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.onlyoffice.document.storage.DocumentDigest;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** 原样写入两份 Office 快照和基于实际写入字节的校验清单。@author WangYunL */
final class EditorVersionArchive {
    static final String MANIFEST_NAME = "校验清单.json";
    static final String SIGNATURE_NAME = "校验清单.sig";
    static final String FORMAT_VERSION_FIELD = "formatVersion";
    static final int FORMAT_VERSION = 1;
    private static final int MAX_STEM_CODE_POINTS = 55;

    private EditorVersionArchive() {
    }

    static void write(Path archive, Pair pair, ObjectMapper json, EditorVersionArchiveSigner signer) throws IOException {
        try (ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(archive)),
            StandardCharsets.UTF_8)) {
            zip.setLevel(Deflater.NO_COMPRESSION);
            Map<String, Object> original = add(zip, pair.original, "原稿");
            Map<String, Object> revised = add(zip, pair.revised, "新版");
            Map<String, Object> manifest = new LinkedHashMap<>(4);
            manifest.put(FORMAT_VERSION_FIELD, FORMAT_VERSION);
            manifest.put("files", Arrays.asList(original, revised));
            byte[] content = json.writerWithDefaultPrettyPrinter().writeValueAsBytes(manifest);
            zip.putNextEntry(new ZipEntry(MANIFEST_NAME));
            zip.write(content);
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry(SIGNATURE_NAME));
            zip.write(signer.sign(content));
            zip.closeEntry();
        }
    }

    private static Map<String, Object> add(ZipOutputStream zip, Source source, String role) throws IOException {
        long size = Files.size(source.path);
        String extension = "." + source.fileType;
        String stem = source.name.replaceFirst("\\.[^.]+$", "")
            .replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_");
        int length = Math.min(MAX_STEM_CODE_POINTS, stem.codePointCount(0, stem.length()));
        String entry = role + "-" + stem.substring(0, stem.offsetByCodePoints(0, length)) + extension;
        zip.putNextEntry(new ZipEntry(entry));
        String actual = DocumentDigest.copySha256(source.path, zip);
        zip.closeEntry();
        if (!source.digest.equals(actual)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "版本内容已经变化，请重新打开时间线");
        }
        Map<String, Object> manifest = new LinkedHashMap<>(8);
        manifest.put("role", role);
        manifest.put("entry", entry);
        manifest.put("fileName", source.name);
        manifest.put("fileType", source.fileType);
        manifest.put("bytes", size);
        manifest.put("sha256", actual);
        return manifest;
    }

    /** 已核对身份和谱系的有序原稿、新版。@author WangYunL */
    static final class Pair {
        private final Source original;
        private final Source revised;

        Pair(Source original, Source revised) {
            this.original = original;
            this.revised = revised;
        }
    }

    /** 由版本服务提供的快照位置与客户端所选摘要。@author WangYunL */
    static final class Source {
        private final Path path;
        private final String name;
        private final String fileType;
        private final String digest;

        Source(Path path, String name, String fileType, String digest) {
            this.path = path;
            this.name = name;
            this.fileType = fileType;
            this.digest = digest;
        }
    }
}
