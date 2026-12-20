package com.onlyoffice.ocr;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Collections;
import java.util.Map;

/** 接收预览页或原位置行框的 PNG，返回供工作台使用的文字。@author WangYunL */
@RestController
class MineruOcrController {
    private final MineruOcrClient client;

    MineruOcrController(MineruOcrClient client) {
        this.client = client;
    }

    @PostMapping(path = "/api/ocr/mineru", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    Map<String, String> recognize(@RequestParam("image") MultipartFile image,
                                  @RequestParam(value = "scope", defaultValue = OcrScope.PAGE) String scope) throws IOException {
        boolean line = OcrScope.isLine(scope);
        String text = client.recognize(OcrPngInput.read(image));
        return Collections.singletonMap("text", line ? OcrLineText.read(text) : text);
    }
}
