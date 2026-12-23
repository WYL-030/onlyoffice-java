package com.onlyoffice.pdf.page;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.web.DownloadResponses;

import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import javax.servlet.http.HttpServletResponse;

/** 工作台的 PDF 来源选择、页数检查和结果发布入口。@author WangYunL */
@RestController
@RequestMapping("/api/pdf-pages")
class PdfPageController {
    private final PdfPageAssembly service;

    PdfPageController(PdfPageAssembly service) {
        this.service = service;
    }

    @GetMapping("/sources")
    List<LocalDocumentStore.Document> sources() throws IOException {
        return service.sources();
    }

    @GetMapping("/sources/{id}")
    Map<String, Object> describe(@PathVariable("id") String id) throws IOException {
        return service.describe(id);
    }

    /** 供 PDF.js 在浏览器渲染源页，响应字节与页面组的版本摘要一致。@author WangYunL */
    @GetMapping("/sources/{id}/preview")
    void preview(@PathVariable("id") String id, @RequestParam("revision") String revision, HttpServletResponse response)
        throws IOException {
        Path snapshot = service.previewSnapshot(id, revision);
        try {
            response.setContentType(MediaType.APPLICATION_PDF_VALUE);
            response.setHeader(HttpHeaders.CACHE_CONTROL, CacheControl.noStore().getHeaderValue());
            response.setContentLengthLong(Files.size(snapshot));
            Files.copy(snapshot, response.getOutputStream());
        } finally {
            Files.deleteIfExists(snapshot);
        }
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    PdfPageAssembly.AssemblyResult create(@RequestBody JsonNode request) throws IOException {
        return service.assemble(request);
    }

    /** 仅交付临时合并附件，响应完成或中断后清理。@author WangYunL */
    @PostMapping("/download")
    void download(@RequestBody JsonNode request, HttpServletResponse response) throws IOException {
        Path file = Files.createTempFile("office-pdf-merged-", ".pdf");
        try {
            String filename = service.download(request, file);
            DownloadResponses.sendAttachment(response, filename, MediaType.APPLICATION_PDF_VALUE, file);
        } finally {
            Files.deleteIfExists(file);
        }
    }

    /** 所有分组成功后再发送附件，失败仍可返回正常的业务错误。@author WangYunL */
    @PostMapping("/split")
    void split(@RequestBody JsonNode request, HttpServletResponse response) throws IOException {
        Path archive = Files.createTempFile("office-pdf-split-", ".zip");
        try {
            String filename = service.split(request, archive);
            response.setContentType("application/zip");
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                .filename(filename, StandardCharsets.UTF_8).build().toString());
            response.setHeader(HttpHeaders.CACHE_CONTROL, CacheControl.noStore().getHeaderValue());
            response.setContentLengthLong(Files.size(archive));
            Files.copy(archive, response.getOutputStream());
        } finally {
            Files.deleteIfExists(archive);
        }
    }
}
