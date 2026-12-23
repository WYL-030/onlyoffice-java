package com.onlyoffice.pdf.page;

import com.onlyoffice.document.storage.LocalDocumentStore;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** 以稳定序号归档独立 PDF，只占用一个待归档的临时 PDF。@author WangYunL */
final class PdfPageSplitArchive {
    private static final String ZIP_SUFFIX = ".zip";
    private static final String PDF_SUFFIX = ".pdf";
    private static final String TRAILING_DOT = ".";
    private static final int MAX_TITLE_CODE_POINTS = 60;
    private static final Pattern INVALID_NAME = Pattern.compile("[\\\\/:*?\"<>|\\p{Cntrl}]");
    private static final Pattern UNSAFE_TITLE = Pattern.compile("[\\\\/:*?\"<>|\\p{Cc}\\p{Cf}]");
    private static final Pattern EDGE_DOTS = Pattern.compile("^[.\\s]+|[.\\s]+$");
    private static final Pattern RESERVED_NAME = Pattern.compile("(?i)^(?:CON|PRN|AUX|NUL|COM[1-9¹²³]|LPT[1-9¹²³])(?:\\..*)?$");
    private static final Pattern EXTENSION = Pattern.compile("(?i)\\.(zip|pdf)$");

    private PdfPageSplitArchive() {
    }

    static String name(String value) {
        String stem = EXTENSION.matcher(utf8Name(value).trim()).replaceFirst("").trim();
        if (stem.isEmpty() || stem.endsWith(TRAILING_DOT) || stem.length() + ZIP_SUFFIX.length() > LocalDocumentStore.MAX_FILENAME_LENGTH
            || INVALID_NAME.matcher(stem).find() || RESERVED_NAME.matcher(stem).matches()) {
            throw PdfPagePlan.invalid("请填写适用于 ZIP 下载的结果文件名");
        }
        return stem + ZIP_SUFFIX;
    }

    static void write(Path archive, String name, List<String> titles, long limit, PdfWriter writer) throws IOException {
        String stem = name.substring(0, name.length() - ZIP_SUFFIX.length());
        Path part = Files.createTempFile("office-pdf-split-part-", ".pdf");
        try (ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(archive)), StandardCharsets.UTF_8)) {
            long bytes = 0;
            for (int index = 0; index < titles.size(); index++) {
                writer.write(index, part);
                bytes += Files.size(part);
                verifySize(bytes, limit);
                zip.putNextEntry(new ZipEntry(entryName(index + 1, titles.get(index), stem)));
                Files.copy(part, zip);
                zip.closeEntry();
            }
        } finally {
            Files.deleteIfExists(part);
        }
        verifySize(Files.size(archive), limit);
    }

    /** 章节名作为单个文件名处理，序号区分重名组，缺省时保留原命名。@author WangYunL */
    private static String entryName(int number, String title, String fallback) {
        String display = utf8Name(title).trim();
        if (display.toLowerCase(Locale.ROOT).endsWith(PDF_SUFFIX)) {
            display = display.substring(0, display.length() - PDF_SUFFIX.length());
        }
        String stem = EDGE_DOTS.matcher(UNSAFE_TITLE.matcher(display).replaceAll("_")).replaceAll("");
        if (stem.codePointCount(0, stem.length()) > MAX_TITLE_CODE_POINTS) {
            stem = stem.substring(0, stem.offsetByCodePoints(0, MAX_TITLE_CODE_POINTS));
        }
        stem = EDGE_DOTS.matcher(stem).replaceAll("");
        return String.format(Locale.ROOT, "%02d-%s.pdf", number, stem.isEmpty() ? fallback : stem);
    }

    /** UTF-8 编码替换孤立代理字符，避免旧版 JDK 在写 ZIP 条目时中止。@author WangYunL */
    private static String utf8Name(String value) {
        return new String(value.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);
    }

    private static void verifySize(long bytes, long limit) {
        if (bytes > limit) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "拆分结果总大小超过文件库大小上限");
        }
    }

    /** 由公共页面渲染器填充指定分组的临时文件。@author WangYunL */
    interface PdfWriter {
        /**
         * 生成一份分组 PDF。
         *
         * @param group 页面组索引，从零开始
         * @param target 临时 PDF 文件
         * @throws IOException 文件读写失败时抛出
         * @author WangYunL
         */
        void write(int group, Path target) throws IOException;
    }
}
