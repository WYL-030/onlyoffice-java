package com.onlyoffice.workbook.comparison;

import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;

import java.io.BufferedOutputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.servlet.http.HttpServletResponse;

/** 先生成完整的 UTF-8 标记包，再作为文件流响应。@author WangYunL */
final class WorkbookMarkedPairArchive {
    private static final String ZIP_NAME = "左右标记工作簿.zip";
    private static final String WORKBOOK_SUFFIX = ".xlsx";
    private static final int MAX_NAME_CODE_POINTS = 55;
    private static final long MAX_ARCHIVE_BYTES = 64L * 1024 * 1024;

    private WorkbookMarkedPairArchive() {
    }

    static void write(Path archive, WorkbookComparisonSource original, WorkbookComparisonSource revised, WorkbookComparisonResult result,
                      List<WorkbookComparisonResult.Change> changes) throws IOException {
        try (ZipOutputStream zip = new ZipOutputStream(new LimitedOutput(new BufferedOutputStream(Files.newOutputStream(archive))),
            StandardCharsets.UTF_8)) {
            zip.setLevel(Deflater.NO_COMPRESSION);
            writeWorkbook(original, result.sheets, changes, true, zip);
            writeWorkbook(revised, result.sheets, changes, false, zip);
            zip.setLevel(Deflater.DEFAULT_COMPRESSION);
            zip.putNextEntry(new ZipEntry("差异清单.csv"));
            WorkbookMarkManifest.write(zip, result, changes);
            zip.closeEntry();
        }
    }

    private static void writeWorkbook(WorkbookComparisonSource input, List<WorkbookComparisonResult.SheetPair> sheets,
                                      List<WorkbookComparisonResult.Change> changes, boolean original, ZipOutputStream zip) throws IOException {
        String stem = input.name.substring(0, input.name.length() - WORKBOOK_SUFFIX.length());
        stem = stem.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_");
        int size = stem.codePointCount(0, stem.length());
        if (size > MAX_NAME_CODE_POINTS) {
            stem = stem.substring(0, stem.offsetByCodePoints(0, MAX_NAME_CODE_POINTS));
        }
        String prefix = original ? "原表标记-" : "新版标记-";
        zip.putNextEntry(new ZipEntry(prefix + stem + WORKBOOK_SUFFIX));
        if (WorkbookChangeMarks.apply(input.workbook, sheets, changes, original)) {
            input.workbook.write(new EntryOutput(zip));
        } else {
            Files.copy(input.snapshot, zip);
        }
        zip.closeEntry();
    }

    static void send(Path zip, HttpServletResponse response) throws IOException {
        response.setContentType("application/zip");
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
            .filename(ZIP_NAME, StandardCharsets.UTF_8).build().toString());
        response.setHeader(HttpHeaders.CACHE_CONTROL, CacheControl.noStore().getHeaderValue());
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setContentLengthLong(Files.size(zip));
        Files.copy(zip, response.getOutputStream());
    }

    /** 工作簿内部 ZIP 的关闭动作不影响外层附件流。@author WangYunL */
    private static class EntryOutput extends FilterOutputStream {
        EntryOutput(OutputStream output) {
            super(output);
        }

        @Override
        public void write(byte[] buffer, int offset, int size) throws IOException {
            out.write(buffer, offset, size);
        }

        @Override
        public void close() throws IOException {
            flush();
        }
    }

    /** 记录文件实写大小，超限时不向浏览器发送半个压缩包。@author WangYunL */
    private static final class LimitedOutput extends FilterOutputStream {
        private long written;

        LimitedOutput(OutputStream output) {
            super(output);
        }

        @Override
        public void write(int value) throws IOException {
            count(1);
            out.write(value);
        }

        @Override
        public void write(byte[] buffer, int offset, int size) throws IOException {
            count(size);
            out.write(buffer, offset, size);
        }

        private void count(int size) {
            written += size;
            if (written > MAX_ARCHIVE_BYTES) {
                throw WorkbookComparisonResult.tooLarge("标记压缩包超过 64 MB，请缩小比较范围后重试");
            }
        }
    }
}
