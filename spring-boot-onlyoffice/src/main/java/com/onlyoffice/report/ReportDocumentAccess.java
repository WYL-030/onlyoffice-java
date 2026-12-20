package com.onlyoffice.report;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

/** 报告文件写入和历史快照保护，供通用文档和回调入口共同校验。@author WangYunL */
@Component
public class ReportDocumentAccess {
    private final ReportDataStore data;

    ReportDocumentAccess(ReportDataStore data) {
        this.data = data;
    }

    /** 配置、回调与报告状态推进统一持有本地状态库的写入锁。@author WangYunL */
    public Object writeLock() {
        return data;
    }

    /** 只读取一次报告库后过滤通用文档列表。@author WangYunL */
    public Set<String> hiddenDocumentIds(String username, boolean admin) throws IOException {
        return hiddenDocumentIds(username, admin, false);
    }

    /** 保留待领取报告在有复核权限的用户列表中的可见性。@author WangYunL */
    public Set<String> hiddenDocumentIds(String username, boolean admin, boolean reviewer) throws IOException {
        Set<String> hidden = new HashSet<>();
        if (!admin) {
            for (ReportRecords.Report report : data.reports()) {
                if (!canRead(report, username, false, reviewer)) {
                    hidden.addAll(report.documentIds);
                    hidden.add(report.documentId);
                    hidden.add(report.submittedDocumentId);
                    report.versions.forEach(version -> hidden.add(version.documentId));
                }
            }
            hidden.remove(null);
        }
        return hidden;
    }

    /** 上传或复制中断后，尚未登记的内部文件不对业务用户开放。@author WangYunL */
    public boolean isManagedDocument(String documentId) throws IOException {
        for (ReportRecords.Report report : data.reports()) {
            if (ownsDocument(report, documentId)) {
                return true;
            }
        }
        for (ReportRecords.Template template : data.templates()) {
            if (documentId.equals(template.documentId)) {
                return true;
            }
        }
        return false;
    }

    /** 批量识别全部已登记的报告和模板文件。@author WangYunL */
    public Set<String> managedDocumentIds() throws IOException {
        Set<String> managed = new HashSet<>();
        for (ReportRecords.Report report : data.reports()) {
            managed.addAll(report.documentIds);
            managed.add(report.documentId);
            managed.add(report.submittedDocumentId);
            report.versions.forEach(version -> managed.add(version.documentId));
        }
        for (ReportRecords.Template template : data.templates()) {
            managed.add(template.documentId);
        }
        managed.remove(null);
        return managed;
    }

    /** 报告文档仅向该报告的书写者、复核者及管理员开放。@author WangYunL */
    public boolean canRead(String documentId, String username, boolean admin) throws IOException {
        return canRead(documentId, username, admin, false);
    }

    /** 具有业务复核角色时允许查看待领取的报告。@author WangYunL */
    public boolean canRead(String documentId, String username, boolean admin, boolean reviewer) throws IOException {
        if (admin) {
            return true;
        }
        for (ReportRecords.Report report : data.reports()) {
            if (ownsDocument(report, documentId)) {
                return canRead(report, username, false, reviewer);
            }
        }
        return true;
    }

    /** 回调同样使用编辑者账户校验，已送审、旧版和模板文件均不可覆盖。@author WangYunL */
    public void checkEdit(String documentId, String username) throws IOException {
        for (ReportRecords.Report report : data.reports()) {
            if (ownsDocument(report, documentId)) {
                if (documentId.equals(report.documentId) && report.editable()
                    && username != null && username.equals(report.writerUsername)) {
                    return;
                }
                throw denied("报告文件已锁定，只有当前书写者可以编辑草稿");
            }
        }
        for (ReportRecords.Template template : data.templates()) {
            if (documentId.equals(template.documentId)) {
                throw denied("已发布的模板文件仅可查看");
            }
        }
    }

    static boolean canRead(ReportRecords.Report report, String username, boolean admin, boolean reviewer) {
        return admin || Objects.equals(username, report.writerUsername) || Objects.equals(username, report.reviewerUsername)
            || reviewer && report.reviewerUsername == null && !report.editable();
    }

    private boolean ownsDocument(ReportRecords.Report report, String documentId) {
        return report.documentIds.contains(documentId)
            || documentId.equals(report.documentId) || documentId.equals(report.submittedDocumentId)
            || report.versions.stream().anyMatch(version -> documentId.equals(version.documentId));
    }

    static ResponseStatusException denied(String message) {
        return new ResponseStatusException(HttpStatus.FORBIDDEN, message);
    }
}
