package com.onlyoffice.pdf.attachment;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.pdf.copy.PdfCopyService;
import com.onlyoffice.pdf.page.PdfPagePlan;
import com.onlyoffice.web.DownloadResponses;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.zip.Deflater;
import java.util.zip.ZipOutputStream;
import javax.servlet.http.HttpServletResponse;

/** 从经授权的 PDF 保存版本导出位图附件。@author WangYunL */
@RestController
@RequestMapping("/api/pdf-embedded-images")
class PdfEmbeddedImageController {
    private static final String ALL = "all";
    private static final int MAX_PAGES = 100;
    private static final int PDF_SUFFIX_LENGTH = 4;
    private static final String ZIP = "application/zip";
    private final PdfCopyService copies;

    PdfEmbeddedImageController(PdfCopyService copies) {
        this.copies = copies;
    }

    @PostMapping("/{id}")
    void download(@PathVariable("id") String id, @RequestBody JsonNode body, HttpServletResponse response) throws IOException {
        Instant revision = PdfCopyService.sourceVersion(body.path("sourceUpdatedAt").asText());
        String range = body.path("pages").asText("");
        try (PdfCopyService.Download archive = copies.create(id, revision, "-内嵌图片", (pdf, target) -> export(pdf, target, range))) {
            String filename = archive.name.substring(0, archive.name.length() - PDF_SUFFIX_LENGTH) + ".zip";
            DownloadResponses.sendAttachment(response, filename, ZIP, archive.file);
        }
    }

    private void export(PDDocument source, Path target, String range) throws IOException {
        if (!source.getCurrentAccessPermission().canExtractContent()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "来源 PDF 不允许提取内容");
        }
        List<Integer> pages = pages(source.getNumberOfPages(), range);
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(target))) {
            zip.setLevel(Deflater.NO_COMPRESSION);
            PdfEmbeddedImageArchive archive = new PdfEmbeddedImageArchive(zip);
            for (Integer number : pages) {
                PDPage page = source.getPage(number - 1);
                new PdfEmbeddedImageEngine(page, number, archive).processPage(page);
            }
            archive.finish();
        }
    }

    /** 保持用户选页次序，相同页只扫描一次。@author WangYunL */
    private List<Integer> pages(int count, String range) {
        if (ALL.equals(range)) {
            if (count > MAX_PAGES) {
                throw PdfPagePlan.invalid("一次最多提取 100 页，请指定页段");
            }
            List<Integer> result = new ArrayList<>(count);
            for (int page = 1; page <= count; page++) {
                result.add(page);
            }
            return result;
        }
        List<Integer> result = PdfPagePlan.parsePages(range, MAX_PAGES);
        if (result.stream().anyMatch(page -> page > count)) {
            throw PdfPagePlan.invalid("提取页码超出来源 PDF 的实际范围");
        }
        return new ArrayList<>(new LinkedHashSet<>(result));
    }
}
