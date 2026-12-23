package com.onlyoffice.pdf.layout;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.pdf.copy.PdfCopyService;
import com.onlyoffice.web.DownloadResponses;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import javax.servlet.http.HttpServletResponse;

/** PDF 可视区域裁剪的附件入口。@author WangYunL */
@RestController
@RequestMapping("/api/pdf-crop")
final class PdfCropController {
    private final PdfCropService service;

    PdfCropController(PdfCropService service) {
        this.service = service;
    }

    @PostMapping("/{id}")
    void crop(@PathVariable("id") String id, @RequestBody JsonNode request, HttpServletResponse response) throws IOException {
        try (PdfCopyService.Download result = service.crop(id, PdfCropRequest.read(request))) {
            DownloadResponses.sendAttachment(response, result.name, MediaType.APPLICATION_PDF_VALUE, result.file);
        }
    }
}
