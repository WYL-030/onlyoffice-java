package com.onlyoffice.ocr;

import org.springframework.http.HttpStatus;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.ByteBuffer;

/** 校验浏览器生成的 PNG 的体积与像素尺寸，再交给本地模型。@author WangYunL */
final class OcrPngInput {
    private static final long PNG_SIGNATURE = 0x89504E470D0A1A0AL;
    private static final int IHDR = 0x49484452;
    private static final int IHDR_DATA_BYTES = 13;
    private static final int MIN_HEADER_BYTES = 33;
    private static final int MAX_EDGE = 2048;
    private static final int MAX_BYTES = 18 * 1024 * 1024;

    private OcrPngInput() {
    }

    static byte[] read(MultipartFile image) throws IOException {
        return readImage(image).data;
    }

    /** 提供已校验的原图尺寸，用于将识别坐标换算到页面比例。@author WangYunL */
    static Image readImage(MultipartFile image) throws IOException {
        if (image.getSize() > MAX_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "识别图像超过 18 MiB");
        }
        byte[] data = image.getBytes();
        ByteBuffer header = ByteBuffer.wrap(data);
        if (data.length < MIN_HEADER_BYTES || header.getLong() != PNG_SIGNATURE
                || header.getInt() != IHDR_DATA_BYTES || header.getInt() != IHDR) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "请提供有效的 PNG 识别图像");
        }
        int width = header.getInt();
        int height = header.getInt();
        if (width < 1 || height < 1 || width > MAX_EDGE || height > MAX_EDGE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "PNG 识别图像的宽和高须在 1 至 2048 像素之间");
        }
        return new Image(data, width, height);
    }

    /** 保存同一次读取的图像字节和尺寸。@author WangYunL */
    static final class Image {
        final byte[] data;
        final int width;
        final int height;

        private Image(byte[] data, int width, int height) {
            this.data = data;
            this.width = width;
            this.height = height;
        }
    }
}
