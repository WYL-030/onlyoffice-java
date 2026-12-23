package com.onlyoffice.pdf.compression;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** 为 PDF 压缩选项统一定义图像像素和编码质量。@author WangYunL */
enum PdfCompressionProfile {
    /** 仅优化 PDF 对象存储，保留图像流。 */
    LOSSLESS("lossless", 0, 1f),
    /** 保留较长的图像边长及较高 JPEG 质量。 */
    CLEAR("clear", 2600, 0.86f),
    /** 在预览清晰度与传输大小之间折中。 */
    BALANCED("balanced", 1800, 0.74f),
    /** 缩小图像像素，适合对体积有明确要求时选用。 */
    SMALL("small", 1280, 0.60f);

    final String code;
    final int maximumEdge;
    final float quality;

    PdfCompressionProfile(String code, int maximumEdge, float quality) {
        this.code = code;
        this.maximumEdge = maximumEdge;
        this.quality = quality;
    }

    static PdfCompressionProfile read(String code) {
        for (PdfCompressionProfile choice : values()) {
            if (choice.code.equals(code)) {
                return choice;
            }
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择有效的 PDF 压缩档位");
    }
}
