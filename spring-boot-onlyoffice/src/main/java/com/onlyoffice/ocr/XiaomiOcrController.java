package com.onlyoffice.ocr;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Collections;
import java.util.Map;

/** 通过工作台同源接口处理整页预览和可搜索 PDF 的单行识别。@author WangYunL */
@RestController
class XiaomiOcrController {
    private final XiaomiOcrClient client;

    XiaomiOcrController(XiaomiOcrClient client) {
        this.client = client;
    }

    @PostMapping(path = "/api/ocr/xiaomi", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    Map<String, String> recognize(@RequestParam("image") MultipartFile image,
                                  @RequestParam(value = "scope", defaultValue = OcrScope.PAGE) String scope) throws IOException {
        boolean line = OcrScope.isLine(scope);
        String text = client.recognize(OcrPngInput.read(image), line);
        return Collections.singletonMap("text", line ? XiaomiOcrText.line(text) : XiaomiOcrText.page(text));
    }
}
