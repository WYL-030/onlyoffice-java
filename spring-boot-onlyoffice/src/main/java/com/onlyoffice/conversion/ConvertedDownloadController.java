package com.onlyoffice.conversion;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.DocumentConversionCatalog;
import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.word.markdown.WordMarkdownArchive;
import com.onlyoffice.word.markdown.WordMarkdownExport;

import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.Semaphore;
import javax.servlet.http.HttpServletResponse;

/** 普通文件的直接格式下载，沿用转换队列的权限及可用格式。@author WangYunL */
@RestController
@RequestMapping("/api/onlyoffice/conversion/{id:[0-9a-f-]{36}}")
class ConvertedDownloadController {
    private static final int MAX_TRANSFERS = 2;
    private static final String MARKDOWN_FORMAT = "md";
    private final Semaphore slots = new Semaphore(MAX_TRANSFERS);
    private final DocumentConversionCatalog catalog;
    private final EditableCopyService conversion;
    private final LocalDocumentStore documents;
    private final WordMarkdownExport markdown;
    private final WordMarkdownArchive archives;

    /**
     * 组装单文件转换、Markdown 正文与图文归档下载入口。
     *
     * @param catalog 文件来源和输出格式校验
     * @param conversion 可编辑副本转换
     * @param documents 本地文档存储
     * @param markdown 单个 Markdown 输出
     * @param archives 图文压缩包输出
     * @author WangYunL
     * @since 2026-12-20
     */
    ConvertedDownloadController(DocumentConversionCatalog catalog, EditableCopyService conversion, LocalDocumentStore documents,
                                WordMarkdownExport markdown, WordMarkdownArchive archives) {
        this.catalog = catalog;
        this.conversion = conversion;
        this.documents = documents;
        this.markdown = markdown;
        this.archives = archives;
    }

    @GetMapping("/download-formats")
    List<String> formats(@PathVariable("id") String id) throws IOException {
        return catalog.targetsFor(id);
    }

    /**
     * 根据单文件下载格式选择处理入口，图文归档独立校验来源和并发额度。
     *
     * @param id 来源文件标识
     * @param request 下载格式请求
     * @param response 浏览器附件响应
     * @throws IOException 文件读取或发送失败
     * @author WangYunL
     * @since 2026-12-20
     */
    @PostMapping("/download-as")
    void download(@PathVariable("id") String id, @RequestBody JsonNode request, HttpServletResponse response) throws IOException {
        String requested = request.path("format").asText();
        if (DocumentConversionCatalog.MARKDOWN_ARCHIVE.equals(requested)) {
            archives.download(id, null, response);
            return;
        }
        if (MARKDOWN_FORMAT.equals(requested)) {
            downloadMarkdown(id, response);
            return;
        }
        DocumentFormat output = DocumentFormat.fromName("conversion." + requested);
        LocalDocumentStore.Document source = catalog.require(id, output);
        if (!slots.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "正在生成其他格式下载，请稍后重试");
        }
        try (EditableCopyService.Output prepared = prepare(source, output)) {
            catalog.require(id, output);
            response.setContentType(output.mediaType());
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                .filename(prepared.name, StandardCharsets.UTF_8).build().toString());
            response.setHeader(HttpHeaders.CACHE_CONTROL, CacheControl.noStore().getHeaderValue());
            response.setContentLengthLong(Files.size(prepared.path));
            Files.copy(prepared.path, response.getOutputStream());
        } finally {
            slots.release();
        }
    }

    /** 从已保存的快照生成 UTF-8 Markdown，沿用下载并发限制。@author WangYunL */
    private void downloadMarkdown(String id, HttpServletResponse response) throws IOException {
        LocalDocumentStore.Document source = catalog.requireMarkdownSource(id);
        if (!slots.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "正在生成其他格式下载，请稍后重试");
        }
        try {
            byte[] data = markdown.write(source);
            String name = catalog.requireMarkdownSource(id).getName();
            String exported = name.substring(0, name.lastIndexOf('.')) + ".md";
            response.setContentType("text/markdown;charset=UTF-8");
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                .filename(exported, StandardCharsets.UTF_8).build().toString());
            response.setHeader(HttpHeaders.CACHE_CONTROL, CacheControl.noStore().getHeaderValue());
            response.setContentLength(data.length);
            response.getOutputStream().write(data);
        } finally {
            slots.release();
        }
    }

    private EditableCopyService.Output prepare(LocalDocumentStore.Document source, DocumentFormat target) {
        EditableCopyService.Output output = null;
        boolean valid = false;
        try {
            output = conversion.prepare(source, target, true);
            documents.validateConvertedFile(output.path, target);
            valid = true;
            return output;
        } catch (IOException | IllegalArgumentException failure) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "文档服务未能生成有效的目标格式");
        } finally {
            if (!valid && output != null) {
                output.close();
            }
        }
    }
}
