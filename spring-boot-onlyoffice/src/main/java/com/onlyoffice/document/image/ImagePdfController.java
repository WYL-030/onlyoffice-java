package com.onlyoffice.document.image;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.pdf.copy.PdfCopyService;
import com.onlyoffice.web.DownloadResponses;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import javax.servlet.http.HttpServletResponse;

/** 文件库图片合成 PDF 后按附件下载。@author WangYunL */
@RestController
@RequestMapping("/api/image-pdf")
final class ImagePdfController {
    private final ImagePdfService service;

    ImagePdfController(ImagePdfService service) {
        this.service = service;
    }

    @PostMapping
    void download(@RequestBody JsonNode body, HttpServletResponse response) throws IOException {
        try (PdfCopyService.Download result = service.create(ImagePdfRequest.read(body))) {
            DownloadResponses.sendAttachment(response, result.name, MediaType.APPLICATION_PDF_VALUE, result.file);
        }
    }
}
