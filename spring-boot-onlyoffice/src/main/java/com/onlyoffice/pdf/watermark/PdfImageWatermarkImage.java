package com.onlyoffice.pdf.watermark;

import com.onlyoffice.document.image.JpegExifOrientation;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.springframework.http.HttpStatus;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Iterator;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;

/** 检测实际图像格式，限制解码体积并保留 PNG 透明通道。@author WangYunL */
final class PdfImageWatermarkImage {
    private static final int MAX_BYTES = 5 * 1024 * 1024;
    private static final long MAX_PIXELS = 12_000_000L;
    private static final String JPEG = "JPEG";
    private static final String PNG = "PNG";
    final PDImageXObject image;
    final JpegExifOrientation orientation;

    private PdfImageWatermarkImage(PDImageXObject image, JpegExifOrientation orientation) {
        this.image = image;
        this.orientation = orientation;
    }

    static PdfImageWatermarkImage read(PDDocument pdf, MultipartFile file) throws IOException {
        checkBytes(file.getSize());
        byte[] bytes = file.getBytes();
        checkBytes(bytes.length);
        try (MemoryCacheImageInputStream input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                throw unreadable();
            }
            ImageReader reader = readers.next();
            try {
                return readPixels(pdf, bytes, input, reader);
            } finally {
                reader.dispose();
            }
        } catch (IOException failure) {
            throw unreadable();
        }
    }

    private static PdfImageWatermarkImage readPixels(PDDocument pdf, byte[] bytes, MemoryCacheImageInputStream input,
                                                     ImageReader reader) throws IOException {
        String format = reader.getFormatName();
        boolean jpeg = JPEG.equalsIgnoreCase(format);
        if (!jpeg && !PNG.equalsIgnoreCase(format)) {
            throw unreadable();
        }
        reader.setInput(input);
        long pixels = (long) reader.getWidth(0) * reader.getHeight(0);
        if (pixels > MAX_PIXELS) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "图片水印最多 1200 万像素");
        }
        JpegExifOrientation orientation = jpeg ? JpegExifOrientation.read(reader) : JpegExifOrientation.NORMAL;
        PDImageXObject image = jpeg ? JPEGFactory.createFromStream(pdf, new ByteArrayInputStream(bytes))
            : LosslessFactory.createFromImage(pdf, reader.read(0));
        return new PdfImageWatermarkImage(image, orientation);
    }

    private static void checkBytes(long bytes) {
        if (bytes > MAX_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "图片水印最多 5 MiB");
        }
    }

    private static ResponseStatusException unreadable() {
        return new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "请选择可读取的 JPG、JPEG 或 PNG 图片");
    }
}
