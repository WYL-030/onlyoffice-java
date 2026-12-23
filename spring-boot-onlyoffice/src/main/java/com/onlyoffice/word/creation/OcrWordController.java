package com.onlyoffice.word.creation;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.web.DownloadResponses;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.servlet.http.HttpServletResponse;

/** 下载由用户选定和校对的 OCR 文字，不在文件库中产生记录。@author WangYunL */
@RestController
@RequestMapping("/api/ocr/word")
final class OcrWordController {
    @PostMapping
    void download(@RequestBody JsonNode body, HttpServletResponse response) throws IOException {
        OcrWordRequest request = OcrWordRequest.read(body);
        Path result = Files.createTempFile("ocr-word-", ".docx");
        try {
            OcrWordWriter.write(request, result);
            DownloadResponses.sendAttachment(response, "识别文字.docx", DocumentFormat.DOCX.mediaType(), result);
        } finally {
            Files.deleteIfExists(result);
        }
    }
}
