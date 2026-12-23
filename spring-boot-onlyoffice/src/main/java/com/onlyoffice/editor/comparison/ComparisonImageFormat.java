package com.onlyoffice.editor.comparison;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.server.ResponseStatusException;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.Locale;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;

/** 按内容识别图片媒体类型，只读取尺寸元数据，限制浏览器需要处理的像素量。@author WangYunL */
final class ComparisonImageFormat {
    private static final int MAX_EDGE = 16000;
    private static final long MAX_PIXELS = 40000000L;
    private static final MediaType WEBP = MediaType.valueOf("image/webp");
    private static final MediaType BMP = MediaType.valueOf("image/bmp");
    private static final int WEBP_HEADER_SIZE = 20;
    private static final int WEBP_FORMAT_OFFSET = 8;
    private static final int VP8_SIGNATURE_OFFSET = 23;
    private static final String RIFF = "RIFF";
    private static final String WEBP_FORMAT = "WEBP";
    private static final String VP8_EXTENDED = "VP8X";
    private static final String VP8_LOSSLESS = "VP8L";
    private static final String VP8_LOSSY = "VP8 ";
    private static final int MIN_LOSSLESS_SIZE = 25;
    private static final int MIN_EXTENDED_SIZE = 30;
    private static final int FRAME_WIDTH_MASK = 0x3fff;
    private static final int VP8L_SIGNATURE = 0x2f;
    private static final int VP8_SIGNATURE = 0x2a019d;
    private static final int CANVAS_WIDTH = 24;
    private static final int CANVAS_HEIGHT = 27;
    private static final int VP8_WIDTH = 26;
    private static final int VP8_HEIGHT = 28;

    private ComparisonImageFormat() {
    }

    static MediaType read(byte[] image) {
        if (image.length >= WEBP_HEADER_SIZE && RIFF.equals(ascii(image, 0))
            && WEBP_FORMAT.equals(ascii(image, WEBP_FORMAT_OFFSET))) {
            return webp(image);
        }
        try (MemoryCacheImageInputStream input = new MemoryCacheImageInputStream(new ByteArrayInputStream(image))) {
            Iterator<ImageReader> candidates = ImageIO.getImageReaders(input);
            if (!candidates.hasNext()) {
                throw unsupported();
            }
            ImageReader reader = candidates.next();
            try {
                MediaType type = mediaType(reader.getFormatName());
                reader.setInput(input, true, true);
                verifySize(reader.getWidth(0), reader.getHeight(0));
                if (type.equals(MediaType.IMAGE_GIF)) {
                    // GIF 逻辑画布可大于首帧，按画布再检查一次。@author WangYunL
                    ByteBuffer gif = ByteBuffer.wrap(image).order(ByteOrder.LITTLE_ENDIAN);
                    verifySize(Short.toUnsignedInt(gif.getShort(6)), Short.toUnsignedInt(gif.getShort(8)));
                }
                return type;
            } finally {
                reader.dispose();
            }
        } catch (IOException | IndexOutOfBoundsException failure) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "图片内容无法读取", failure);
        }
    }

    private static MediaType mediaType(String name) {
        switch (name.toLowerCase(Locale.ROOT)) {
            case "png": return MediaType.IMAGE_PNG;
            case "jpeg":
            case "jpg": return MediaType.IMAGE_JPEG;
            case "gif": return MediaType.IMAGE_GIF;
            case "bmp": return BMP;
            default: throw unsupported();
        }
    }

    /** 按 RIFF 扩展画布、无损头或有损关键帧头读取 WebP 尺寸。@author WangYunL */
    private static MediaType webp(byte[] bytes) {
        ByteBuffer input = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        long fileLength = Integer.toUnsignedLong(input.getInt(4)) + 8;
        if (fileLength != bytes.length) {
            throw unsupported();
        }
        String chunk = ascii(bytes, 12);
        if (VP8_EXTENDED.equals(chunk) && bytes.length >= MIN_EXTENDED_SIZE) {
            verifySize(size24(bytes, CANVAS_WIDTH) + 1, size24(bytes, CANVAS_HEIGHT) + 1);
        } else if (VP8_LOSSLESS.equals(chunk) && bytes.length >= MIN_LOSSLESS_SIZE
            && Byte.toUnsignedInt(bytes[WEBP_HEADER_SIZE]) == VP8L_SIGNATURE) {
            int packed = input.getInt(WEBP_HEADER_SIZE + 1);
            verifySize((packed & FRAME_WIDTH_MASK) + 1, ((packed >>> 14) & FRAME_WIDTH_MASK) + 1);
        } else if (VP8_LOSSY.equals(chunk) && bytes.length >= MIN_EXTENDED_SIZE && size24(bytes, VP8_SIGNATURE_OFFSET) == VP8_SIGNATURE) {
            verifySize(input.getShort(VP8_WIDTH) & FRAME_WIDTH_MASK, input.getShort(VP8_HEIGHT) & FRAME_WIDTH_MASK);
        } else {
            throw unsupported();
        }
        return WEBP;
    }

    private static String ascii(byte[] data, int offset) {
        return new String(data, offset, 4, StandardCharsets.US_ASCII);
    }

    private static int size24(byte[] data, int offset) {
        return Byte.toUnsignedInt(data[offset]) | Byte.toUnsignedInt(data[offset + 1]) << 8
            | Byte.toUnsignedInt(data[offset + 2]) << 16;
    }

    private static void verifySize(int width, int height) {
        if (width < 1 || height < 1 || width > MAX_EDGE || height > MAX_EDGE || (long) width * height > MAX_PIXELS) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "图片像素尺寸超过对照上限，可在 Word 中查看");
        }
    }

    private static ResponseStatusException unsupported() {
        return new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "该图片格式请在 Word 中查看");
    }
}
