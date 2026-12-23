package com.onlyoffice.document.folder;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.batch.LibraryFolderArchive;
import com.onlyoffice.document.storage.LocalDocumentStore;

import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import javax.servlet.http.HttpServletResponse;

/** 普通文档库共享文件夹和文件位置入口。@author WangYunL */
@RestController
@RequestMapping("/api/document-folders")
class LibraryFolderController {
    private static final MediaType XLSX = MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
    private final LibraryFolderService folders;
    private final LibraryFolderIntakeService intake;
    private final LibraryFolderArchive archives;
    private final LibraryFolderInventory inventory;
    private final LibraryFolderBatchCopy batchCopies;
    private final LibraryFolderTreeUpload treeUpload;

    LibraryFolderController(LibraryFolderService folders, LibraryFolderIntakeService intake, LibraryFolderArchive archives,
                            LibraryFolderInventory inventory, LibraryFolderBatchCopy batchCopies, LibraryFolderTreeUpload treeUpload) {
        this.folders = folders;
        this.intake = intake;
        this.archives = archives;
        this.inventory = inventory;
        this.batchCopies = batchCopies;
        this.treeUpload = treeUpload;
    }

    @GetMapping
    Map<String, Object> catalog() throws IOException {
        return folders.catalog();
    }

    /** 下载所选目录和子目录的 Excel 清单，沿用目录的工作台浏览权限。@author WangYunL */
    @GetMapping("/{id}/inventory")
    ResponseEntity<byte[]> inventory(@PathVariable("id") String id) throws IOException {
        LibraryFolderInventory.Attachment report = inventory.export(LibraryFolderRequests.uuid(id));
        return ResponseEntity.ok().contentType(XLSX).cacheControl(CacheControl.noStore())
            .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                .filename(report.filename, StandardCharsets.UTF_8).build().toString()).body(report.bytes);
    }

    /** 仅下载所选共享文件夹及其子目录，归档成功后才发送 ZIP 响应。@author WangYunL */
    @GetMapping("/{id}/download")
    void download(@PathVariable("id") String id, @RequestParam(value = "includeChecksums", defaultValue = "false") boolean includeChecksums,
                  HttpServletResponse response) throws IOException {
        try (LibraryFolderArchive.Archive archive = archives.build(LibraryFolderRequests.uuid(id), includeChecksums)) {
            response.setContentType("application/zip");
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                .filename(archive.filename, StandardCharsets.UTF_8).build().toString());
            response.setHeader(HttpHeaders.CACHE_CONTROL, CacheControl.noStore().getHeaderValue());
            response.setContentLengthLong(Files.size(archive.path));
            Files.copy(archive.path, response.getOutputStream());
        }
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    LibraryFolderStore.Folder create(@RequestBody JsonNode request) {
        return folders.create(request);
    }

    @PostMapping("/{id}/rename")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void rename(@PathVariable("id") String id, @RequestBody JsonNode request) {
        folders.rename(LibraryFolderRequests.uuid(id), request);
    }

    @PostMapping("/{id}/move")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void move(@PathVariable("id") String id, @RequestBody JsonNode request) {
        folders.move(LibraryFolderRequests.uuid(id), request);
    }

    @PostMapping("/{id}/remove")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(@PathVariable("id") String id, @RequestBody JsonNode request) {
        folders.remove(LibraryFolderRequests.uuid(id), request);
    }

    @PostMapping("/files/move")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void moveFiles(@RequestBody JsonNode request) throws IOException {
        folders.moveFiles(request);
    }

    /** 先确认选定文件夹的目录层级，再由上传队列逐个发布文档。@author WangYunL */
    @PostMapping("/upload-paths")
    LibraryFolderTreeUpload.Destination uploadPaths(@RequestBody JsonNode request) {
        return treeUpload.prepare(request);
    }

    /** 直接在选定目录发布上传文件，批量队列仍逐项保存。@author WangYunL */
    @PostMapping(value = "/{id}/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    LocalDocumentStore.Document upload(@PathVariable("id") String id, @RequestParam("operationId") String operationId,
                                       @RequestParam("file") MultipartFile file) throws IOException {
        return intake.upload(LibraryFolderRequests.uuid(id), operationId, file);
    }

    @PostMapping("/{id}/blank")
    @ResponseStatus(HttpStatus.CREATED)
    LocalDocumentStore.Document blank(@PathVariable("id") String id, @RequestBody JsonNode request) throws IOException {
        return intake.blank(LibraryFolderRequests.uuid(id), request);
    }

    /** 共享文件夹直接接收同格式副本，沿用目录数据库不可用提示。@author WangYunL */
    @PostMapping("/{id}/copy")
    @ResponseStatus(HttpStatus.CREATED)
    LocalDocumentStore.Document copy(@PathVariable("id") String id, @RequestBody JsonNode request) throws IOException {
        return intake.copy(LibraryFolderRequests.uuid(id), request);
    }

    /** 批量复制普通文件到实际共享目录，响应保留原选择顺序。@author WangYunL */
    @PostMapping("/{id}/copy-batch")
    List<LibraryFolderBatchCopy.Result> copyBatch(@PathVariable("id") String id, @RequestBody JsonNode request) throws IOException {
        return batchCopies.copy(LibraryFolderRequests.uuid(id), request);
    }

    @ExceptionHandler(BadSqlGrammarException.class)
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    Map<String, String> unavailable() {
        return Collections.singletonMap("message", "共享文件夹暂不可用，请检查对应数据库的文件夹脚本");
    }
}
