package com.onlyoffice.report;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/** 独立报告编辑、版本和复核接口。@author WangYunL */
@RestController
@RequestMapping("/api/reports")
class ReportController {
    private final ReportWorkflow reports;
    private final ReportDocumentBridge documents;

    ReportController(ReportWorkflow reports, ReportDocumentBridge documents) {
        this.reports = reports;
        this.documents = documents;
    }

    @GetMapping
    public List<Map<String, Object>> list(Authentication user) throws IOException {
        return reports.list(user);
    }

    @GetMapping("/{id}")
    public Map<String, Object> get(@PathVariable String id, Authentication user) throws IOException {
        return reports.require(id, user).view();
    }

    @PreAuthorize("hasAnyRole('WRITER', 'ADMIN')")
    @PostMapping
    public ResponseEntity<Map<String, Object>> create(@RequestBody CreateReport request, Authentication user) throws IOException {
        return ResponseEntity.status(201).body(reports.create(request, user).view());
    }

    /** 私有上传直接进入报告库，上传原件不会出现在共享文档列表中。@author WangYunL */
    @PreAuthorize("hasAnyRole('WRITER', 'ADMIN')")
    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Map<String, Object>> upload(@RequestParam("file") MultipartFile file,
                                                      @RequestParam Map<String, String> fields,
                                                      Authentication user) throws IOException {
        CreateReport request = new CreateReport();
        request.title = fields.get("title");
        request.reportType = fields.get("reportType");
        request.writerUsername = fields.get("writerUsername");
        request.reviewerUsername = fields.get("reviewerUsername");
        request.detectorLabel = fields.get("detectorLabel");
        request.reviewerLabel = fields.get("reviewerLabel");
        return ResponseEntity.status(201).body(reports.upload(request, file, user).view());
    }

    @PreAuthorize("hasAnyRole('WRITER', 'ADMIN')")
    @PostMapping("/{id}/start-writing")
    public Map<String, Object> startWriting(@PathVariable String id, Authentication user) throws IOException {
        return reports.start(id, user).view();
    }

    @PreAuthorize("hasAnyRole('WRITER', 'ADMIN')")
    @PostMapping("/{id}/replace-source")
    public Map<String, Object> replaceSource(@PathVariable String id, @RequestBody ReplaceSource request,
                                             Authentication user) throws IOException {
        return reports.replaceSource(id, request.documentId, user).view();
    }

    /** 私有替换只改变工作稿，旧文档继续保存在版本历史中。@author WangYunL */
    @PreAuthorize("hasAnyRole('WRITER', 'ADMIN')")
    @PostMapping(value = "/{id}/replace-source-upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String, Object> replaceSourceUpload(@PathVariable String id, @RequestParam("file") MultipartFile file,
                                                   Authentication user) throws IOException {
        return reports.replaceSourceUpload(id, file, user).view();
    }

    @PreAuthorize("hasAnyRole('WRITER', 'ADMIN')")
    @PostMapping("/{id}/complete-writing")
    public Map<String, Object> completeWriting(@PathVariable String id, @RequestBody CompleteWriting request,
                                                Authentication user) throws IOException {
        return reports.complete(id, request.documentKey, user).view();
    }

    @GetMapping("/{id}/versions")
    public List<ReportRecords.Version> versions(@PathVariable String id, Authentication user) throws IOException {
        return reports.require(id, user).versions;
    }

    @GetMapping("/{id}/detector-signature")
    public Map<String, Object> detectorOptions(@PathVariable String id, Authentication user) throws IOException {
        return reports.detectorOptions(id, user);
    }

    @PreAuthorize("hasAnyRole('WRITER', 'ADMIN')")
    @PostMapping("/{id}/detector-signature")
    public Map<String, Object> signDetector(@PathVariable String id, @RequestBody SignDetector request,
                                            Authentication user) throws IOException {
        return reports.signDetector(id, request, user).view();
    }

    @PreAuthorize("hasAnyRole('WRITER', 'ADMIN')")
    @PostMapping("/{id}/submit")
    public Map<String, Object> submit(@PathVariable String id, @RequestBody(required = false) SignDetector request,
                                      Authentication user) throws IOException {
        return reports.submit(id, request, user).view();
    }

    @PreAuthorize("hasAnyRole('WRITER', 'ADMIN')")
    @PostMapping("/{id}/withdraw-submission")
    public Map<String, Object> withdrawSubmission(@PathVariable String id, Authentication user) throws IOException {
        return reports.withdrawSubmission(id, user).view();
    }

    @GetMapping("/{id}/review-history")
    public List<ReportRecords.AuditEvent> readReviewHistory(@PathVariable String id, Authentication user) throws IOException {
        return reports.require(id, user).reviews;
    }

    @PreAuthorize("hasAnyRole('REVIEWER', 'ADMIN')")
    @PostMapping("/{id}/review")
    public Map<String, Object> review(@PathVariable String id, @RequestBody Review request,
                                      Authentication user) throws IOException {
        return reports.review(id, request, user).view();
    }

    @PreAuthorize("hasAnyRole('REVIEWER', 'ADMIN')")
    @PostMapping("/{id}/withdraw")
    public Map<String, Object> withdraw(@PathVariable String id, Authentication user) throws IOException {
        return reports.withdraw(id, user).view();
    }

    @GetMapping(value = "/{id}/print", produces = MediaType.APPLICATION_PDF_VALUE)
    public ResponseEntity<byte[]> print(@PathVariable String id, @RequestParam(required = false) Integer version,
                                         Authentication user) throws IOException {
        ReportRecords.Report report = reports.require(id, user);
        String documentId = report.documentId;
        String title = report.title;
        if (version != null) {
            ReportRecords.Version saved = report.versions.stream().filter(value -> value.version == version)
                .findFirst().orElseThrow(() -> new ServiceException("报告历史版本不存在"));
            documentId = saved.documentId;
            title += "-V" + version;
        }
        return pdf(documents.convertToPdf(documentId), title);
    }

    static ResponseEntity<byte[]> pdf(byte[] data, String title) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).contentLength(data.length)
            .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline()
                .filename(title + ".pdf", StandardCharsets.UTF_8).build().toString())
            .body(data);
    }

    /** 上传原件或填充已保存模板后创建报告。@author WangYunL */
    static final class CreateReport {
        public String title;
        public String documentId;
        public String templateId;
        public String reportType;
        public String writerUsername;
        public String reviewerUsername;
        public String detectorLabel;
        public String reviewerLabel;
        public Map<String, String> values;
    }

    /** 浏览器只提供会话标识，服务器核对会话的报告、操作者及最终保存结果。@author WangYunL */
    static final class CompleteWriting {
        public String documentKey;
    }

    /** 使用已上传的修订文件更新当前稿，保留旧文件在版本历史。@author WangYunL */
    static final class ReplaceSource {
        public String documentId;
    }

    /** 校验确认签名时打开的是当前报告版本。@author WangYunL */
    static final class SignDetector {
        public String expectedFileId;
        public Integer expectedVersion;
    }

    /** 提交当前登录复核者的审核结果和意见。@author WangYunL */
    static final class Review {
        public String decision;
        public String comment;
    }
}
