package com.onlyoffice.document.template;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.web.DownloadResponses;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import javax.servlet.http.HttpServletResponse;

/** 模板字段扫描、数据源预览及批量发布沿用工作台认证。@author WangYunL */
@RestController
@RequestMapping("/api/document-templates")
class TemplateMergeController {
    private final TemplateMergeService merge;
    private final TemplateMergeWorkbook workbook;

    TemplateMergeController(TemplateMergeService merge, TemplateMergeWorkbook workbook) {
        this.merge = merge;
        this.workbook = workbook;
    }

    @GetMapping("/merge-sources")
    List<LocalDocumentStore.Document> sources(@RequestParam(value = "includeCsv", defaultValue = "false") boolean includeCsv) throws IOException {
        return workbook.sources(includeCsv);
    }

    @GetMapping("/merge-sources/{id}/sheets")
    List<String> sheets(@PathVariable("id") String id) throws IOException {
        return workbook.sheets(id);
    }

    @PostMapping("/merge-sources/{id}/rows")
    TemplateMergeWorkbook.Table rows(@PathVariable("id") String id, @RequestBody JsonNode request) throws IOException {
        return workbook.rows(id, request.path("sheet").asText(""),
            request.path("encoding").asText("UTF-8"), request.path("separator").asText("comma"));
    }

    @GetMapping("/{id}/merge-fields")
    List<String> fields(@PathVariable("id") String id) throws IOException {
        return merge.fields(id);
    }

    /** 重新读取本人模板字段，直接交付可回传的 XLSX 填写表。@author WangYunL */
    @GetMapping("/{id}/merge-input")
    void inputWorkbook(@PathVariable("id") String id, HttpServletResponse response) throws IOException {
        List<String> headings = merge.fields(id);
        Path result = Files.createTempFile("word-template-input-", ".xlsx");
        try {
            TemplateMergeInputWorkbook.write(headings, result);
            DownloadResponses.sendAttachment(response, "Word-模板填写表.xlsx", DocumentFormat.XLSX.mediaType(), result);
        } finally {
            Files.deleteIfExists(result);
        }
    }

    @PostMapping("/{id}/merge")
    @ResponseStatus(HttpStatus.CREATED)
    List<TemplateMergeService.Result> merge(@PathVariable("id") String id, @RequestBody JsonNode request) throws IOException {
        return merge.generate(id, request);
    }

    /** 直接下载批量 DOCX 和行号清单，产物保留到附件响应结束。@author WangYunL */
    @PostMapping("/{id}/merge-zip")
    void archive(@PathVariable("id") String id, @RequestBody JsonNode request, HttpServletResponse response) throws IOException {
        sendArchive(id, request, response, false);
    }

    /** 交付按源记录顺序生成的 PDF 和行号清单。@author WangYunL */
    @PostMapping("/{id}/merge-pdf-zip")
    void pdfArchive(@PathVariable("id") String id, @RequestBody JsonNode request, HttpServletResponse response) throws IOException {
        sendArchive(id, request, response, true);
    }

    private void sendArchive(String id, JsonNode request, HttpServletResponse response, boolean pdf) throws IOException {
        Path result = Files.createTempFile("word-template-merge-", ".zip");
        try {
            merge.writeArchive(id, request, result, pdf);
            String name = pdf ? "Word-模板批量PDF.zip" : "Word-模板批量生成.zip";
            DownloadResponses.sendAttachment(response, name, "application/zip", result);
        } finally {
            Files.deleteIfExists(result);
        }
    }

    /** 样稿按单个 DOCX 交付，返回后清理临时文件。@author WangYunL */
    @PostMapping("/{id}/merge-sample")
    void sample(@PathVariable("id") String id, @RequestBody JsonNode request, HttpServletResponse response) throws IOException {
        sendSample(id, request, response, DocumentFormat.DOCX);
    }

    /** 使用单条记录核对打印排版，样稿不会加入文件库。@author WangYunL */
    @PostMapping("/{id}/merge-pdf-sample")
    void pdfSample(@PathVariable("id") String id, @RequestBody JsonNode request, HttpServletResponse response) throws IOException {
        sendSample(id, request, response, DocumentFormat.PDF);
    }

    private void sendSample(String id, JsonNode request, HttpServletResponse response, DocumentFormat format) throws IOException {
        String suffix = "." + format.extension();
        Path result = Files.createTempFile("word-template-sample-", suffix);
        try {
            merge.writeSample(id, request, result, format == DocumentFormat.PDF);
            DownloadResponses.sendAttachment(response, "Word-模板样稿" + suffix, format.mediaType(), result);
        } finally {
            Files.deleteIfExists(result);
        }
    }
}
