package com.onlyoffice.editor.form;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onlyoffice.config.OnlyOfficeProperties;
import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.editor.PdfFormService;
import com.onlyoffice.web.DownloadResponses;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

/** PDF 表单接口及独立提交回调。@author WangYunL */
@RestController
@RequestMapping("/api/pdf-forms")
public class PdfFormController {
    public static final String CALLBACK_PATH = "/api/pdf-forms/callback";
    private static final int MAX_CALLBACK_BYTES = 1048576;
    private static final Logger LOG = LoggerFactory.getLogger(PdfFormController.class);
    private final PdfFormService forms;
    private final PdfFormFieldExport fieldExport;
    private final PdfFormSources sources;
    private final OnlyOfficeProperties properties;
    private final ObjectMapper json;

    PdfFormController(PdfFormService forms, PdfFormFieldExport fieldExport, PdfFormSources sources,
                      OnlyOfficeProperties properties, ObjectMapper json) {
        this.forms = forms;
        this.fieldExport = fieldExport;
        this.sources = sources;
        this.properties = properties;
        this.json = json;
    }

    @GetMapping("/sources")
    public List<LocalDocumentStore.Document> sources() throws IOException {
        return sources.list();
    }

    @GetMapping
    public List<Map<String, Object>> list() {
        return forms.list();
    }

    /** 先核对整批归属并完成写入，再发送附件，失败时不交付部分字段。@author WangYunL */
    @PostMapping("/export-fields")
    public void exportFields(@RequestBody JsonNode body, HttpServletResponse response) throws IOException {
        Path result = Files.createTempFile("office-form-fields-", ".json");
        try {
            fieldExport.write(body, result);
            DownloadResponses.sendAttachment(response, "PDF表单-批量提交字段.json", "application/json;charset=UTF-8", result);
        } finally {
            Files.deleteIfExists(result);
        }
    }

    @PostMapping("/open")
    public Map<String, Object> open(@RequestBody JsonNode body) throws IOException {
        return forms.open(body.path("fileId").textValue());
    }

    /** 完成字段汇总后交付 XLSX，不读写已保存的 PDF 提交件。@author WangYunL */
    @PostMapping("/export-fields-xlsx")
    public void exportFieldWorkbook(@RequestBody JsonNode body, HttpServletResponse response) throws IOException {
        Path result = Files.createTempFile("office-form-fields-", ".xlsx");
        try {
            fieldExport.writeWorkbook(body, result);
            DownloadResponses.sendAttachment(response, "PDF表单-提交字段汇总.xlsx", DocumentFormat.XLSX.mediaType(), result);
        } finally {
            Files.deleteIfExists(result);
        }
    }

    @GetMapping("/{key}/status")
    public Map<String, Object> status(@PathVariable("key") String key) {
        return forms.status(key);
    }

    @GetMapping("/{id}")
    public Map<String, Object> detail(@PathVariable("id") String id) throws IOException {
        return forms.detail(id);
    }

    @GetMapping("/{id}/preview")
    public ResponseEntity<FileSystemResource> preview(@PathVariable("id") String id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_PDF)
            .body(new FileSystemResource(forms.preview(id)));
    }

    /**
     * 提交普通 PDF 的填写值，显式指定草稿轮次时同时清理该轮次。
     *
     * @param id 本人表单填写会话标识
     * @param values 以原模板字段键命名的填写值对象
     * @param draftRevision 待清理的草稿轮次，省略或留空时仅提交
     * @return 已保存的本人提交记录
     * @throws IOException 读取表单、生成或保存提交件失败
     * @author WangYunL
     * @since 2026-12-19
     */
    @PostMapping("/{id}/submit")
    public Map<String, Object> submit(@PathVariable("id") String id, @RequestBody JsonNode values,
            @RequestParam(value = "draftRevision", defaultValue = "") String draftRevision) throws IOException {
        return forms.submit(id, values, draftRevision);
    }

    @GetMapping("/{id}/download")
    public ResponseEntity<byte[]> download(@PathVariable("id") String id) {
        String name = forms.requireRecord(id).get("name").toString();
        String filename = name.substring(0, name.lastIndexOf('.')) + "-已填写.pdf";
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_PDF)
            .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(filename, StandardCharsets.UTF_8).build().toString())
            .body(forms.result(id));
    }

    /** 固定版从本人保存的提交件生成，不回写提交记录。@author WangYunL */
    @GetMapping("/{id}/download-fixed")
    public void downloadFixed(@PathVariable("id") String id, HttpServletResponse response) throws IOException {
        String name = forms.requireRecord(id).get("name").toString();
        String filename = name.substring(0, name.lastIndexOf('.')) + "-填写固定版.pdf";
        byte[] submitted = forms.result(id);
        Path target = Files.createTempFile("office-form-fixed-", ".pdf");
        try {
            PdfFormFixedCopy.write(submitted, target, properties.maxFileSizeBytes());
            DownloadResponses.sendAttachment(response, filename, MediaType.APPLICATION_PDF_VALUE, target);
        } finally {
            Files.deleteIfExists(target);
        }
    }

    /** 失败时采用 ONLYOFFICE 回调错误格式，日志不含填写值与凭证。@author WangYunL */
    @PostMapping("/callback")
    public Map<String, Integer> callback(@RequestParam(value = "ticket", required = false) String ticket,
                                          HttpServletRequest request) {
        try (ByteArrayOutputStream content = new ByteArrayOutputStream()) {
            if (request.getContentLengthLong() <= MAX_CALLBACK_BYTES) {
                PdfFormService.copyLimited(request.getInputStream(), content, MAX_CALLBACK_BYTES);
                JsonNode body = json.readTree(content.toByteArray());
                if (body != null && body.isObject() && forms.callback(body, ticket, request.getHeader(properties.getJwtHeader()))) {
                    return Collections.singletonMap("error", 0);
                }
            }
        } catch (IOException | RuntimeException failure) {
            LOG.warn("PDF 表单回调未处理，原因={}", failure.getClass().getSimpleName());
        }
        return Collections.singletonMap("error", 1);
    }
}
