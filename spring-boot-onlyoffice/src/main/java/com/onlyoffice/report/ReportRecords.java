package com.onlyoffice.report;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashSet;
import java.util.Set;

/** 保存报告主指针、历史版本、模板和医生档案。@author WangYunL */
final class ReportRecords {
    private ReportRecords() { }

    /** 报告主记录。图片快照只供服务端校验，响应显式投影。@author WangYunL */
    static final class Report {
        public String id;
        public String title;
        public String documentId;
        public String fileType;
        public String reportType;
        public String status;
        public String writerUsername;
        public String reviewerUsername;
        public String detectorUsername;
        public String detectorName;
        public byte[] detectorImage;
        public String detectorLabel;
        public String reviewerLabel;
        public String reviewerName;
        public byte[] reviewerImage;
        public String reviewComment;
        public String lastEditorKey;
        public Set<String> completedEditorKeys = new LinkedHashSet<>();
        public String submittedDocumentId;
        public String preSubmitStatus;
        public int submittedVersion;
        public int version;
        public int currentVersion;
        public Instant updatedAt;
        public List<Version> versions = new ArrayList<>();
        public List<String> documentIds = new ArrayList<>();
        public List<AuditEvent> reviews = new ArrayList<>();

        boolean editable() {
            return ReportStates.DRAFT.equals(status) || ReportStates.WRITING.equals(status)
                || ReportStates.UPLOADED.equals(status) || ReportStates.REJECTED.equals(status);
        }

        boolean ngs() {
            return ReportStates.NGS.equals(reportType);
        }

        Map<String, Object> view() {
            Map<String, Object> fields = new LinkedHashMap<>();
            fields.put("id", id);
            fields.put("title", title);
            fields.put("documentId", documentId);
            fields.put("fileType", fileType);
            fields.put("reportType", reportType);
            fields.put("status", status);
            fields.put("auditStatus", editable() && !ReportStates.REJECTED.equals(status) ? null : status);
            fields.put("writerUsername", writerUsername);
            fields.put("reviewerUsername", reviewerUsername);
            fields.put("detectorName", detectorName);
            fields.put("reviewerName", reviewerName);
            fields.put("reviewComment", reviewComment);
            fields.put("version", version);
            fields.put("currentVersion", currentVersion);
            fields.put("updatedAt", updatedAt);
            return fields;
        }
    }

    /** 指向独立、不再变更的历史快照。@author WangYunL */
    static final class Version {
        public int version;
        public String documentId;
        public String source;
        public String creator;
        public Instant createdAt;
    }

    /** 单独保留每次送审、撤回、通过和驳回的操作及文档指针。@author WangYunL */
    static final class AuditEvent {
        public String action;
        public String status;
        public String username;
        public String documentId;
        public String comment;
        public Instant createdAt;
    }

    /** 已保存的本地 Word 模板。@author WangYunL */
    static final class Template {
        public String id;
        public String title;
        public String documentId;
        public String reportType;
        public String detectorLabel;
        public String reviewerLabel;
        public Instant createdAt;
        public Set<String> fields = new LinkedHashSet<>();
    }

    /** 登录用户自身的医生档案。@author WangYunL */
    static final class Doctor {
        public String name;
        public byte[] signature;

        Map<String, Object> view() {
            Map<String, Object> fields = new LinkedHashMap<>();
            fields.put("name", name);
            fields.put("hasSignature", signature != null && signature.length > 0);
            return fields;
        }
    }
}
