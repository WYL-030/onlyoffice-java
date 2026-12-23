package com.onlyoffice.pdf.page;

import com.onlyoffice.web.DownloadResponses;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.servlet.http.HttpServletResponse;

/** 返回一次性页面提取附件，响应结束后清理成品。@author WangYunL */
@RestController
class PdfTemporaryPagesController {
    private final PdfTemporaryPages extractor;

    PdfTemporaryPagesController(PdfTemporaryPages extractor) {
        this.extractor = extractor;
    }

    @PostMapping(value = "/api/documents/pdf-pages/extract-temporary", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    void extract(@RequestParam("pdf") MultipartFile pdf, @RequestParam("range") String range,
                 @RequestParam(value = "preserveNavigation", defaultValue = "false") boolean navigation,
                 @RequestParam(value = "preservePageLabels", defaultValue = "false") boolean pageLabels,
                 HttpServletResponse response)
        throws IOException {
        Path output = Files.createTempFile("office-preview-pages-result-", ".pdf");
        try {
            extractor.extract(pdf, range, output, navigation, pageLabels);
            DownloadResponses.sendAttachment(response, "打印选页.pdf", MediaType.APPLICATION_PDF_VALUE, output);
        } finally {
            Files.deleteIfExists(output);
        }
    }
}
