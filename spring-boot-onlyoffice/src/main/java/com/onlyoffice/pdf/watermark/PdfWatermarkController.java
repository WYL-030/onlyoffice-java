package com.onlyoffice.pdf.watermark;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.pdf.copy.PdfCopyService;
import com.onlyoffice.web.DownloadResponses;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import javax.servlet.http.HttpServletResponse;

/** 文字水印副本的下载入口。@author WangYunL */
@RestController
@RequestMapping("/api/pdf-watermark")
final class PdfWatermarkController {
    private final PdfWatermarkService service;
    private final PdfImageWatermarkService images;

    PdfWatermarkController(PdfWatermarkService service, PdfImageWatermarkService images) {
        this.service = service;
        this.images = images;
    }

    @PostMapping("/{id}")
    void watermark(@PathVariable("id") String id, @RequestBody JsonNode body, HttpServletResponse response) throws IOException {
        try (PdfCopyService.Download result = service.watermark(id, PdfWatermarkRequest.read(body))) {
            DownloadResponses.sendAttachment(response, result.name, MediaType.APPLICATION_PDF_VALUE, result.file);
        }
    }

    /** 图片只用于生成当前水印副本，来源文件通过原有副本入口授权。@author WangYunL */
    @PostMapping(value = "/{id}/image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    void image(@PathVariable("id") String id, @RequestPart("settings") JsonNode settings,
               @RequestPart("image") MultipartFile image, HttpServletResponse response) throws IOException {
        try (PdfCopyService.Download result = images.watermark(id, PdfImageWatermarkRequest.read(settings), image)) {
            DownloadResponses.sendAttachment(response, result.name, MediaType.APPLICATION_PDF_VALUE, result.file);
        }
    }
}
