package com.onlyoffice.conversion.image;

import com.onlyoffice.conversion.ConversionSourceStore;
import com.onlyoffice.document.storage.LocalDocumentStore;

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
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** 将 Office 保存快照的图片部件原样打包，不重编码源图。@author WangYunL */
@Service
final class OfficeImagesExport {
    private static final int MIB = 1024 * 1024;
    private static final long MAX_SOURCE = 64L * MIB;
    private static final long MAX_IMAGE = 25L * MIB;
    private static final long MAX_IMAGES = 64L * MIB;
    private static final int BUFFER_SIZE = 16384;
    private final ConversionSourceStore sources;
    private final Semaphore transfers = new Semaphore(2);

    OfficeImagesExport(ConversionSourceStore sources) {
        this.sources = sources;
    }

    void write(LocalDocumentStore.Document document, Path output) throws IOException {
        if (document.getSize() > MAX_SOURCE) {
            throw limit("Office 源文件最多 64 MiB");
        }
        if (!transfers.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "正在生成其他图片包，请稍后重试");
        }
        try (ConversionSourceStore.Source source = sources.registerDocument(document)) {
            if (Files.size(source.path) > MAX_SOURCE) {
                throw limit("Office 源文件最多 64 MiB");
            }
            try (OPCPackage archive = OPCPackage.open(source.path.toFile(), PackageAccess.READ)) {
                writeArchive(OfficeImageParts.collect(archive, document.format()), output);
            } catch (InvalidFormatException | IllegalArgumentException unreadable) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "无法读取 Office 图片部件，请检查文件", unreadable);
            }
        } finally {
            transfers.release();
        }
    }

    private void writeArchive(List<OfficeImageParts.Image> images, Path output) throws IOException {
        byte[] buffer = new byte[BUFFER_SIZE];
        StringBuilder csv = new StringBuilder("\uFEFF文件名,包内图片部件,引用部件,原始字节数\r\n");
        long total = 0;
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(output))) {
            zip.setLevel(Deflater.NO_COMPRESSION);
            for (OfficeImageParts.Image image : images) {
                long copied = image(zip, image, buffer, total);
                total += copied;
                csv.append(csvCell(image.filename)).append(',').append(csvCell(image.part.getPartName().getName()))
                    .append(',').append(csvCell(String.join("、", image.sources))).append(',').append(copied).append("\r\n");
            }
            zip.putNextEntry(new ZipEntry("内嵌图片清单.csv"));
            zip.write(csv.toString().getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
    }

    /** 读取实际字节检查上限，避免依赖压缩包声明的大小。@author WangYunL */
    private long image(ZipOutputStream zip, OfficeImageParts.Image image, byte[] buffer, long total) throws IOException {
        long count = 0;
        zip.putNextEntry(new ZipEntry(image.filename));
        try (InputStream input = image.part.getInputStream()) {
            int read;
            while ((read = input.read(buffer)) != -1) {
                count += read;
                if (count > MAX_IMAGE || total + count > MAX_IMAGES) {
                    throw limit("单个图片最多 25 MiB，图片合计最多 64 MiB");
                }
                zip.write(buffer, 0, read);
            }
        }
        if (count == 0) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Office 图片部件无有效数据");
        }
        zip.closeEntry();
        return count;
    }

    private static String csvCell(String value) {
        // 附件名固定、包内部件以斜杠开头，双引号仅按 CSV 规则转义。@author WangYunL
        return '"' + value.replace("\"", "\"\"") + '"';
    }

    private static ResponseStatusException limit(String message) {
        return new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, message);
    }
}
