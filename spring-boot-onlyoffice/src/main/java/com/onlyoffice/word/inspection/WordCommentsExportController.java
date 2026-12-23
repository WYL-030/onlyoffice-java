package com.onlyoffice.word.inspection;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.web.DownloadResponses;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.servlet.http.HttpServletResponse;

/** 文件库 Word 批注汇总附件接口。@author WangYunL */
@RestController
class WordCommentsExportController {
    private final WordCommentsBatchExport export;

    WordCommentsExportController(WordCommentsBatchExport export) {
        this.export = export;
    }

    @PostMapping("/api/documents/word-comments/export")
    void download(@RequestBody JsonNode body, HttpServletResponse response) throws IOException {
        Path output = Files.createTempFile("word-comments-", ".xlsx");
        try {
            export.write(body, output);
            DownloadResponses.sendAttachment(response, "Word批注汇总.xlsx", DocumentFormat.XLSX.mediaType(), output);
        } finally {
            Files.deleteIfExists(output);
        }
    }
}
