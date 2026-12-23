package com.onlyoffice.editor.comparison;

import com.onlyoffice.editor.EditorSessions;

import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.servlet.http.HttpServletResponse;

/** 将有序原始快照或标记副本原样装入 UTF-8 ZIP 附件。@author WangYunL */
final class ComparisonPairArchive {
    private static final String DOCX_SUFFIX = ".docx";
    private static final int MAX_NAME_CODE_POINTS = 55;

    private ComparisonPairArchive() {
    }

    /** 先在受控快照目录生成完整包，验证成功后才写入 HTTP 响应。@author WangYunL */
    static void write(EditorSessions.PreviewPair copies, String filename, HttpServletResponse response) throws IOException {
        Path archive = Files.createFile(copies.original.snapshot.resolveSibling(EditorSessions.newKey() + ".snapshot"));
        try {
            try (ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(archive)),
                StandardCharsets.UTF_8)) {
                // DOCX 本身已压缩，流式打包避免重复压缩大文档或将附件全部载入内存。@author WangYunL
                zip.setLevel(Deflater.NO_COMPRESSION);
                addFile(zip, copies.original, "原稿");
                addFile(zip, copies.revised, "新版");
            }
            response.setContentType("application/zip");
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                .filename(filename, StandardCharsets.UTF_8).build().toString());
            response.setHeader(HttpHeaders.CACHE_CONTROL, CacheControl.noStore().getHeaderValue());
            response.setContentLengthLong(Files.size(archive));
            Files.copy(archive, response.getOutputStream());
        } finally {
            Files.deleteIfExists(archive);
        }
    }

    private static void addFile(ZipOutputStream zip, EditorSessions.Session copy, String role) throws IOException {
        String name = copy.document.getName();
        String stem = name.substring(0, name.length() - DOCX_SUFFIX.length());
        // 限制条目长度并替换 Windows 保留字符；角色前缀可区分同名文件。@author WangYunL
        stem = stem.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_");
        if (stem.codePointCount(0, stem.length()) > MAX_NAME_CODE_POINTS) {
            stem = stem.substring(0, stem.offsetByCodePoints(0, MAX_NAME_CODE_POINTS));
        }
        zip.putNextEntry(new ZipEntry(role + "-" + stem + DOCX_SUFFIX));
        Files.copy(copy.snapshot, zip);
        zip.closeEntry();
    }
}
