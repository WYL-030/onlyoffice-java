package com.onlyoffice.presentation.media;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.conversion.ConversionSourceStore;
import com.onlyoffice.document.storage.DocumentDigest;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.presentation.slide.PresentationSlideMap;

import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.opc.PackageAccess;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Semaphore;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** 从经过版本核验的原始演示文稿快照导出媒体，直接复制原始字节。@author WangYunL */
@Service
class PresentationMediaExport {
    private static final int MIB = 1024 * 1024;
    private static final long MAX_SOURCE = 100L * MIB;
    private static final long MAX_TOTAL_BYTES = 100L * MIB;
    private static final int BUFFER_SIZE = 16384;
    private static final Pattern REVISION = Pattern.compile("[0-9a-f]{64}");
    private final ConversionSourceStore sources;
    private final Semaphore transfers = new Semaphore(2);

    PresentationMediaExport(ConversionSourceStore sources) {
        this.sources = sources;
    }

    PresentationMediaCatalog.Report inspect(LocalDocumentStore.Document file) throws IOException {
        return scan(file, null, report -> report);
    }

    void export(LocalDocumentStore.Document file, JsonNode payload, Path output) throws IOException {
        String revision = payload.path("revision").asText("");
        if (!REVISION.matcher(revision).matches()) {
            throw invalid("请重新读取 PPTX 媒体清单");
        }
        scan(file, revision, report -> {
            Set<Integer> selected = select(payload.path("ids"), report.entries.size());
            write(output, report, selected);
            return null;
        });
    }

    private <T> T scan(LocalDocumentStore.Document file, String expected, ScanResult<T> action) throws IOException {
        verifySourceSize(file.getSize());
        if (!transfers.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "有其他音视频任务正在处理，请稍后重试");
        }
        try (ConversionSourceStore.Source source = sources.registerDocument(file)) {
            verifySourceSize(Files.size(source.path));
            String hash = DocumentDigest.sha256(source.path);
            if (expected != null && !expected.equals(hash)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "演示文稿已更新，请重新读取媒体清单");
            }
            try (OPCPackage archive = OPCPackage.open(source.path.toFile(), PackageAccess.READ)) {
                return action.read(PresentationMediaCatalog.read(archive, hash));
            } catch (InvalidFormatException | IllegalArgumentException failure) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "无法读取 PPTX 的音视频部件", failure);
            }
        } finally {
            transfers.release();
        }
    }

    private static Set<Integer> select(JsonNode ids, int count) {
        if (!ids.isArray() || ids.isEmpty() || ids.size() > count) {
            throw invalid("请选择清单中可导出的音视频");
        }
        Set<Integer> result = new HashSet<>(ids.size());
        for (JsonNode item : ids) {
            int id = item.asInt(-1);
            if (!item.isIntegralNumber() || !item.canConvertToInt() || id < 1 || id > count || !result.add(id)) {
                throw invalid("媒体编号无效或重复");
            }
        }
        return result;
    }

    private static void write(Path output, PresentationMediaCatalog.Report report, Set<Integer> ids) throws IOException {
        StringBuilder csv = new StringBuilder("\uFEFF文件名,类型,包内部件,原始幻灯片,字节数\r\n");
        byte[] buffer = new byte[BUFFER_SIZE];
        long total = 0;
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(output))) {
            zip.setLevel(Deflater.NO_COMPRESSION);
            for (PresentationMediaCatalog.Entry media : report.entries) {
                if (ids.contains(media.id)) {
                    long length = writeMedia(zip, media, buffer, total);
                    total += length;
                    csv.append(media.filename).append(',').append(media.kind).append(',')
                        .append(csvPart(media.part.getPartName().getName())).append(',')
                        .append(media.pages.stream().map(Objects::toString).collect(Collectors.joining("、")))
                        .append(',').append(length).append("\r\n");
                }
            }
            zip.putNextEntry(new ZipEntry("内嵌音视频清单.csv"));
            zip.write(csv.toString().getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
    }

    private static long writeMedia(ZipOutputStream zip, PresentationMediaCatalog.Entry media, byte[] buffer, long total)
        throws IOException {
        long length = 0;
        zip.putNextEntry(new ZipEntry(media.filename));
        try (InputStream content = media.part.getInputStream()) {
            int count;
            while ((count = content.read(buffer)) != -1) {
                length += count;
                if (total + length > MAX_TOTAL_BYTES) {
                    throw PresentationSlideMap.limit("选中媒体总大小最多 100 MiB，请分批导出");
                }
                zip.write(buffer, 0, count);
            }
        }
        if (length == 0) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "选中音视频包含空部件，请重新选择");
        }
        zip.closeEntry();
        return length;
    }

    /** 包内部件名以斜线开头，按 CSV 的双引号规则写入。@author WangYunL */
    private static String csvPart(String path) {
        return '"' + path.replace("\"", "\"\"") + '"';
    }

    private static void verifySourceSize(long size) {
        if (size > MAX_SOURCE) {
            throw PresentationSlideMap.limit("PPTX 源文件最多 100 MiB");
        }
    }

    private static ResponseStatusException invalid(String text) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, text);
    }

    /** 导出在包内输入流仍有效时执行，清单仅返回可序列化的字段。@author WangYunL */
    @FunctionalInterface
    private interface ScanResult<T> {
        /**
         * 在源包关闭前使用清单或写出附件。
         * @param report 当前源版本的媒体清单
         * @return 读取结果
         * @throws IOException 媒体或附件读写失败
         */
        T read(PresentationMediaCatalog.Report report) throws IOException;
    }
}
