package com.onlyoffice.document.preview;

import com.onlyoffice.document.image.JpegExifOrientation;
import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.document.storage.LocalDocumentStore;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

/** 从授权文件读取一帧有界缩略图，保留透明背景和 JPEG 显示方向。@author WangYunL */
final class LibraryImageThumbnail {
    private static final int MAX_EDGE = 320;
    private static final int MAX_SOURCE_EDGE = 24000;
    private static final long MAX_SOURCE_PIXELS = 80_000_000L;

    private LibraryImageThumbnail() {
    }

    static byte[] png(LocalDocumentStore.Document file) throws IOException {
        try (ImageInputStream input = ImageIO.createImageInputStream(file.content().toFile())) {
            if (input == null) {
                throw new IOException("无法建立缩略图读取流");
            }
            Iterator<ImageReader> candidates = ImageIO.getImageReaders(input);
            if (!candidates.hasNext()) {
                throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "当前图片无法生成缩略图，可打开原图查看");
            }
            ImageReader reader = candidates.next();
            try {
                reader.setInput(input);
                return render(reader);
            } finally {
                reader.dispose();
            }
        } catch (IOException unreadable) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "无法读取缩略图来源图片");
        }
    }

    private static byte[] render(ImageReader reader) throws IOException {
        int width = reader.getWidth(0);
        int height = reader.getHeight(0);
        checkSize(width, height);
        boolean jpeg = DocumentFormat.JPEG.extension().equalsIgnoreCase(reader.getFormatName());
        JpegExifOrientation orientation = jpeg ? JpegExifOrientation.read(reader) : JpegExifOrientation.NORMAL;
        int longest = Math.max(width, height);
        int sample = Math.max(1, longest / MAX_EDGE);
        ImageReadParam parameters = reader.getDefaultReadParam();
        parameters.setSourceSubsampling(sample, sample, 0, 0);
        BufferedImage source = reader.read(0, parameters);
        double scale = Math.min(1.0, (double) MAX_EDGE / longest);
        int orientedWidth = orientation.swapsDimensions() ? height : width;
        int orientedHeight = orientation.swapsDimensions() ? width : height;
        int targetWidth = Math.max(1, (int) Math.round(orientedWidth * scale));
        int targetHeight = Math.max(1, (int) Math.round(orientedHeight * scale));
        BufferedImage preview = new BufferedImage(targetWidth, targetHeight, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = preview.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.drawImage(source, orientation.rasterPlacement(source.getWidth(), source.getHeight(), targetWidth, targetHeight), null);
        } finally {
            graphics.dispose();
            source.flush();
        }
        try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            if (!ImageIO.write(preview, DocumentFormat.PNG.extension(), output)) {
                throw new IOException("缺少 PNG 写入器");
            }
            return output.toByteArray();
        } finally {
            preview.flush();
        }
    }

    private static void checkSize(int width, int height) {
        int longest = Math.max(width, height);
        long pixels = (long) width * height;
        if (pixels < 1 || longest > MAX_SOURCE_EDGE || pixels > MAX_SOURCE_PIXELS) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "图片尺寸超过缩略图范围");
        }
    }
}
