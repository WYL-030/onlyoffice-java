package com.onlyoffice.pdf.attachment;

import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.imageio.ImageIO;

/** 将位图按解码后的原尺寸写为 PNG，并记录共享对象的来源页。@author WangYunL */
final class PdfEmbeddedImageArchive {
    private static final int MAX_IMAGES = 80;
    private static final int MAX_DRAWS = 2000;
    private static final long MAX_PIXELS_PER_IMAGE = 10000000L;
    private static final long MAX_PIXELS = 30000000L;
    private static final long MAX_BYTES = 64L * 1024 * 1024;
    private static final String PNG = "png";
    private final ZipOutputStream zip;
    private final Map<COSBase, Entry> known = new IdentityHashMap<>();
    private final List<Entry> entries = new ArrayList<>();
    private int draws;
    private long pixels;
    private long bytes;

    PdfEmbeddedImageArchive(ZipOutputStream zip) {
        this.zip = zip;
    }

    void append(int page, PDImage image) throws IOException {
        if (++draws > MAX_DRAWS) {
            throw limit("图像调用次数过多，请缩小提取页段");
        }
        if (image.isStencil()) {
            return;
        }
        COSBase key = image instanceof PDImageXObject ? image.getCOSObject() : null;
        Entry previous = key == null ? null : known.get(key);
        if (previous != null) {
            previous.pages.add(page);
            return;
        }
        long size = (long) image.getWidth() * image.getHeight();
        if (size < 1 || size > MAX_PIXELS_PER_IMAGE || pixels + size > MAX_PIXELS) {
            throw limit("图片像素超过提取上限，请缩小页段或使用原始图片文件");
        }
        if (entries.size() >= MAX_IMAGES) {
            throw limit("一次最多提取 80 张内嵌图片");
        }
        Entry item = new Entry("image-" + (entries.size() + 1) + "." + PNG, image.getWidth(), image.getHeight());
        writeImage(image, item.name);
        pixels += size;
        item.pages.add(page);
        entries.add(item);
        if (key != null) {
            known.put(key, item);
        }
    }

    private void writeImage(PDImage image, String name) throws IOException {
        BufferedImage pixels = image.getImage();
        if (pixels == null) {
            throw new IOException("PDF 内嵌图片无法解码");
        }
        try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            if (!ImageIO.write(pixels, PNG, output)) {
                throw new IOException("无法生成 PNG 图片");
            }
            bytes += output.size();
            if (bytes > MAX_BYTES) {
                throw limit("图片 ZIP 超过 64 MiB，请缩小提取页段");
            }
            zip.putNextEntry(new ZipEntry(name));
            output.writeTo(zip);
            zip.closeEntry();
        } finally {
            pixels.flush();
        }
    }

    /** 清单只包含生成文件名、来源物理页码及原图像素尺寸。@author WangYunL */
    void finish() throws IOException {
        if (entries.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "所选页面没有可以单独导出的内嵌位图");
        }
        StringBuilder csv = new StringBuilder("\uFEFF文件名,来源物理页,宽度（像素）,高度（像素）\r\n");
        for (Entry item : entries) {
            StringJoiner pages = new StringJoiner("、");
            item.pages.forEach(page -> pages.add(page.toString()));
            csv.append(item.name).append(',').append(pages).append(',').append(item.width)
                .append(',').append(item.height).append("\r\n");
        }
        zip.putNextEntry(new ZipEntry("内嵌图片清单.csv"));
        zip.write(csv.toString().getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private static ResponseStatusException limit(String message) {
        return new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, message);
    }

    /** 同一个资源可能在一个或多个页面中重复出现，统一记录来源。@author WangYunL */
    private static final class Entry {
        final String name;
        final int width;
        final int height;
        final Set<Integer> pages = new LinkedHashSet<>(4);

        Entry(String name, int width, int height) {
            this.name = name;
            this.width = width;
            this.height = height;
        }
    }
}
