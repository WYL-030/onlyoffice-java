package com.onlyoffice.report;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 本地模板登记、字段扫描和样例 PDF 预览。@author WangYunL */
@RestController
@RequestMapping("/api/report-templates")
class ReportTemplateController {
    private final ReportDataStore data;
    private final ReportDocumentBridge documents;
    private final ReportWordTemplate wordTemplate;

    ReportTemplateController(ReportDataStore data, ReportDocumentBridge documents, ReportWordTemplate wordTemplate) {
        this.data = data;
        this.documents = documents;
        this.wordTemplate = wordTemplate;
    }

    @GetMapping
    public List<ReportRecords.Template> list() throws IOException {
        List<ReportRecords.Template> templates = data.templates();
        templates.sort(Comparator.comparing((ReportRecords.Template template) -> template.createdAt).reversed());
        return templates;
    }

    @PreAuthorize("hasAnyRole('WRITER', 'ADMIN')")
    @PostMapping
    public ResponseEntity<ReportRecords.Template> create(@RequestBody NewTemplate request) throws IOException {
        synchronized (data) {
            if (request.documentId == null || documents.isInternal(request.documentId)) {
                throw ReportDocumentAccess.denied("模板须从通用文档库中已上传的文件建立");
            }
            if (!ReportStates.DOCX.equals(documents.fileType(request.documentId))) {
                throw new ServiceException("仅支持 DOCX 报告模板");
            }
            // 模板专用副本保持冻结，原上传文件仍可单独管理。@author WangYunL
            byte[] source = documents.read(request.documentId);
            ReportRecords.Template template = new ReportRecords.Template();
            template.id = UUID.randomUUID().toString();
            template.title = ReportWorkflow.text(request.title, "模板名称", 120, false);
            template.reportType = ReportWorkflow.reportType(request.reportType);
            template.detectorLabel = ReportWorkflow.text(request.detectorLabel, "检测签名栏标签", 60, true);
            template.reviewerLabel = ReportWorkflow.text(request.reviewerLabel, "复核签名栏标签", 60, true);
            template.fields = wordTemplate.fields(source);
            template.documentId = documents.create(template.title + ".docx", source);
            template.createdAt = Instant.now();
            data.save(template);
            return ResponseEntity.status(201).body(template);
        }
    }

    @PostMapping(value = "/{id}/preview", produces = MediaType.APPLICATION_PDF_VALUE)
    public ResponseEntity<byte[]> preview(@PathVariable String id, @RequestBody(required = false) Map<String, String> values)
        throws IOException {
        ReportRecords.Template template = data.template(id);
        byte[] data = wordTemplate.fill(documents.read(template.documentId), values);
        return ReportController.pdf(documents.previewDocxToPdf(template.title, data), template.title + "-预览");
    }

    /** 选择通用文档库中现有 DOCX，登记为本地模板。@author WangYunL */
    static final class NewTemplate {
        public String title;
        public String documentId;
        public String reportType;
        public String detectorLabel;
        public String reviewerLabel;
    }
}
