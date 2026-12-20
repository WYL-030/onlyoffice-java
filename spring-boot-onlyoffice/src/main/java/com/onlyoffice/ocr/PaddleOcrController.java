package com.onlyoffice.ocr;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;

/** 接收预览图或扫描页，返回可复制文字和用于写回的归一化行框。@author WangYunL */
@RestController
class PaddleOcrController {
    private final PaddleOcrClient client;

    PaddleOcrController(PaddleOcrClient client) {
        this.client = client;
    }

    @PostMapping(path = "/api/ocr/paddle", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    PaddleOcrResult recognize(@RequestParam("image") MultipartFile image) throws IOException {
        return client.recognize(OcrPngInput.readImage(image));
    }
}
