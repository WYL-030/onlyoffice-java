package com.onlyoffice.conversion;

import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.document.version.DocumentRevisionLibrary;
import com.onlyoffice.report.ReportDocumentAccess;
import com.onlyoffice.security.SessionIdentity;
import com.onlyoffice.web.DownloadResponses;

import org.springframework.core.io.FileSystemResource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import javax.servlet.http.HttpServletResponse;

/**
 * 提供正式文档和临时预览的 PDF 输出，以及文档服务的限时取件。
 *
 * @author WangYunL
 */
@RestController
@RequestMapping("/api/onlyoffice/conversion")
class ConversionController {
    private final ConversionService conversionService;
    private final ConversionSourceStore sourceStore;
    private final ReportDocumentAccess documentAccess;
    private final LocalDocumentStore documentStore;
    private final EditableCopyService copies;
    private final DocumentRevisionLibrary revisions;

    ConversionController(ConversionService conversionService, ConversionSourceStore sourceStore,
                         ReportDocumentAccess documentAccess, LocalDocumentStore documentStore, EditableCopyService copies,
                         DocumentRevisionLibrary revisions) {
        this.conversionService = conversionService;
        this.sourceStore = sourceStore;
        this.documentAccess = documentAccess;
        this.documentStore = documentStore;
        this.copies = copies;
        this.revisions = revisions;
    }

    @GetMapping("/{id:[0-9a-f-]{36}}/pdf")
    public void documentPdf(@PathVariable("id") String id, @RequestParam(value = "title", required = false) String title,
                            @RequestParam(value = "revisionId", defaultValue = "") String revisionId,
                            HttpServletResponse response) throws IOException {
        // PDF 输出沿用报告资源的查看权限，尚未绑定的内部文档也需校验。@author WangYunL
        LocalDocumentStore.Document document = revisionId.isEmpty() ? documentStore.require(id) : revisions.source(id, revisionId);
        if (revisionId.isEmpty()) {
            SessionIdentity.requireRead(documentAccess, id, document.isInternal());
        } else if (document.format() != DocumentFormat.DOCX) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "当前接口的归档转换仅支持 Word 文档");
        }
        try (ConversionService.Result result = conversionService.documentToPdf(document, title)) {
            writePdf(result, response);
        }
    }

    /** 共享文件可生成新副本，受业务权限约束的内部文档沿用既有版本流程。@author WangYunL */
    @PostMapping("/{id:[0-9a-f-]{36}}/editable-copy")
    public ResponseEntity<LocalDocumentStore.Document> editableCopy(@PathVariable("id") String id) throws IOException {
        LocalDocumentStore.Document document = documentStore.require(id);
        SessionIdentity.requireRead(documentAccess, id, document.isInternal());
        if (document.isInternal() || documentAccess.isManagedDocument(id)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "业务文件请通过所属流程创建新版本");
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(copies.create(document));
    }

    @PostMapping(value = "/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public void previewPdf(@RequestParam("file") MultipartFile file,
                           @RequestParam(value = "title", required = false) String title,
                           HttpServletResponse response) throws IOException {
        try (InputStream input = file.getInputStream();
             ConversionService.Result result = conversionService.previewDocxToPdf(file.getOriginalFilename(), input, title)) {
            writePdf(result, response);
        }
    }

    @GetMapping("/source/{key}")
    public ResponseEntity<FileSystemResource> source(@PathVariable("key") String key,
                                                     @RequestParam(value = "expireAt", defaultValue = "0") long expiresAt,
                                                     @RequestParam(value = "signature", required = false) String signature)
        throws IOException {
        ConversionSourceStore.Source source = sourceStore.requireSource(key, expiresAt, signature);
        return DownloadResponses.attachment(source.name, source.format.mediaType(), source.path);
    }

    /** 由浏览器 PDF 查看器显示并打印，避免转换临时文件继续留在库中。@author WangYunL */
    private void writePdf(ConversionService.Result result, HttpServletResponse response) throws IOException {
        response.setContentType(MediaType.APPLICATION_PDF_VALUE);
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline()
            .filename(result.name, StandardCharsets.UTF_8).build().toString());
        response.setHeader(HttpHeaders.CACHE_CONTROL, CacheControl.noStore().getHeaderValue());
        response.setContentLengthLong(Files.size(result.path));
        Files.copy(result.path, response.getOutputStream());
    }
}
