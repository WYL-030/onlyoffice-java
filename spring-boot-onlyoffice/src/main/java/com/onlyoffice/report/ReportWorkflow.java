package com.onlyoffice.report;

import com.onlyoffice.security.SessionIdentity;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** 报告书写、送审、签署和版本推进。仅从可信会话及登录身份读取结果。@author WangYunL */
@Service
class ReportWorkflow {
    private static final String ADMIN_ROLE = "ROLE_ADMIN";
    private static final String WRITER_ROLE = "ROLE_WRITER";
    private static final String REVIEWER_ROLE = "ROLE_REVIEWER";
    private static final String PASS = "pass";
    private static final String REJECT = "reject";
    private static final String EDITOR_DOCUMENT_ID = "documentId";
    private static final String EDITOR_USERNAME = "username";
    private static final String EDITOR_PERSISTED = "persisted";
    private static final String EDITOR_EDIT = "edit";
    private final ReportDataStore data;
    private final ReportDocumentBridge documents;
    private final NgsReportWordSignatureService signer;
    private final ReportWordTemplate templateWord;
    private final ReportDocumentAccess access;
    private final UserDetailsService users;

    ReportWorkflow(ReportDataStore data, ReportDocumentBridge documents,
                   NgsReportWordSignatureService signer, ReportWordTemplate templateWord,
                   ReportDocumentAccess access, UserDetailsService users) {
        this.data = data;
        this.documents = documents;
        this.signer = signer;
        this.templateWord = templateWord;
        this.access = access;
        this.users = users;
    }

    List<Map<String, Object>> list(Authentication user) throws IOException {
        List<ReportRecords.Report> reports = data.reports();
        reports.sort(Comparator.comparing((ReportRecords.Report report) -> report.updatedAt).reversed());
        List<Map<String, Object>> response = new ArrayList<>();
        for (ReportRecords.Report report : reports) {
            if (canRead(report, user)) {
                response.add(report.view());
            }
        }
        return response;
    }

    ReportRecords.Report require(String id, Authentication user) throws IOException {
        ReportRecords.Report report = data.report(id);
        if (!canRead(report, user)) {
            throw ReportDocumentAccess.denied("无权访问该报告");
        }
        return report;
    }

    ReportRecords.Report create(ReportController.CreateReport request, Authentication user) throws IOException {
        synchronized (data) {
            ReportRecords.Report report = newReport(request, user);
            String documentId = reportSource(request, report, user);
            return persistNewReport(report, documentId, request.templateId != null, user);
        }
    }

    ReportRecords.Report upload(ReportController.CreateReport fields, MultipartFile file, Authentication user) throws IOException {
        synchronized (data) {
            ReportRecords.Report report = newReport(fields, user);
            validateNgsAccounts(report);
            return persistNewReport(report, uploadSource(report, file), false, user);
        }
    }

    private ReportRecords.Report newReport(ReportController.CreateReport request, Authentication user) {
        ReportRecords.Report report = new ReportRecords.Report();
        report.id = UUID.randomUUID().toString();
        report.title = text(request.title, "报告名称", 120, false);
        report.writerUsername = text(request.writerUsername, "书写人", 100, true);
        if (report.writerUsername == null) {
            report.writerUsername = user.getName();
        }
        if (!user.getName().equals(report.writerUsername) && !admin(user)) {
            throw ReportDocumentAccess.denied("只有管理员可以分配其他书写人");
        }
        verifyAccount(report.writerUsername, WRITER_ROLE);
        report.reviewerUsername = text(request.reviewerUsername, "复核人", 100, true);
        if (report.reviewerUsername != null) {
            verifyAccount(report.reviewerUsername, REVIEWER_ROLE);
        }
        report.reportType = reportType(request.reportType);
        report.detectorLabel = text(request.detectorLabel, "检测签名栏标签", 60, true);
        report.reviewerLabel = text(request.reviewerLabel, "复核签名栏标签", 60, true);
        return report;
    }

    private ReportRecords.Report persistNewReport(ReportRecords.Report report, String documentId,
                                                  boolean fromTemplate, Authentication user) throws IOException {
        report.documentId = documentId;
        report.fileType = documents.fileType(documentId);
        report.status = fromTemplate ? ReportStates.WRITING : ReportStates.UPLOADED;
        String source = fromTemplate ? "generate" : "upload";
        rememberWorkingAndVersion(report, documentId, source, user.getName());
        save(report);
        return report;
    }

    private void validateNgsAccounts(ReportRecords.Report report) {
        if (report.ngs() && report.writerUsername.equals(report.reviewerUsername)) {
            throw new ServiceException("NGS 报告书写人与复核人须为不同账号");
        }
    }

    private String reportSource(ReportController.CreateReport request, ReportRecords.Report report,
                                Authentication user) throws IOException {
        if ((request.documentId == null) == (request.templateId == null)) {
            throw new ServiceException("请选择一个已上传文件或一个已保存模板");
        }
        if (request.templateId != null) {
            ReportRecords.Template template = data.template(request.templateId);
            report.reportType = template.reportType;
            report.detectorLabel = template.detectorLabel;
            report.reviewerLabel = template.reviewerLabel;
            validateNgsAccounts(report);
            byte[] generated = templateWord.fill(documents.read(template.documentId), request.values);
            return documents.create(fileName(report), generated);
        }
        validateNgsAccounts(report);
        return copySource(request.documentId, report, user);
    }

    private String copySource(String sourceId, ReportRecords.Report report, Authentication user) throws IOException {
        assertSourceAccess(sourceId, user);
        String type = documents.fileType(sourceId);
        validateSourceType(type, report);
        if (ReportStates.DOCX.equals(type)) {
            templateWord.validate(documents.read(sourceId));
        }
        return documents.copy(sourceId, report.title + "." + type);
    }

    private String uploadSource(ReportRecords.Report report, MultipartFile file) throws IOException {
        if (file.isEmpty()) {
            throw new ServiceException("报告文件不能为空");
        }
        String name = file.getOriginalFilename();
        int extensionIndex = name == null ? -1 : name.lastIndexOf('.');
        String ext = extensionIndex < 0 ? "" : name.substring(extensionIndex + 1).toLowerCase(Locale.ROOT);
        validateSourceType(ext, report);
        byte[] bytes = file.getBytes();
        if (ReportStates.DOCX.equals(ext)) {
            templateWord.validate(bytes);
        } else {
            templateWord.validatePdf(bytes);
        }
        return documents.create(report.title + "." + ext, bytes);
    }

    private void validateSourceType(String type, ReportRecords.Report report) {
        boolean acceptedPdf = ReportStates.PDF.equals(type) && !report.ngs();
        if (!ReportStates.DOCX.equals(type) && !acceptedPdf) {
            throw new ServiceException("NGS 报告须使用 DOCX，普通报告支持 DOCX 或 PDF");
        }
    }

    ReportRecords.Report start(String id, Authentication user) throws IOException {
        synchronized (data) {
            ReportRecords.Report report = requireWriter(id, user);
            if (!ReportStates.DOCX.equals(documents.fileType(report.documentId))) {
                throw new ServiceException("仅 DOCX 报告支持在线书写");
            }
            if (ReportStates.DRAFT.equals(report.status)) {
                report.status = ReportStates.WRITING;
                save(report);
            }
            return report;
        }
    }

    ReportRecords.Report replaceSource(String id, String sourceId, Authentication user) throws IOException {
        synchronized (data) {
            ReportRecords.Report report = requireWriter(id, user);
            documents.requireEditorClosed(report.documentId);
            if (sourceId == null || sourceId.trim().isEmpty()) {
                throw new ServiceException("请选择已上传的修订文件");
            }
            return replaceCurrent(report, copySource(sourceId, report, user), user);
        }
    }

    ReportRecords.Report replaceSourceUpload(String id, MultipartFile file, Authentication user) throws IOException {
        synchronized (data) {
            ReportRecords.Report report = requireWriter(id, user);
            documents.requireEditorClosed(report.documentId);
            return replaceCurrent(report, uploadSource(report, file), user);
        }
    }

    private ReportRecords.Report replaceCurrent(ReportRecords.Report report, String newDocumentId,
                                                Authentication user) throws IOException {
        report.documentId = newDocumentId;
        report.fileType = documents.fileType(report.documentId);
        report.detectorUsername = null;
        report.detectorName = null;
        report.detectorImage = null;
        report.reviewerName = null;
        report.reviewComment = null;
        report.status = ReportStates.UPLOADED;
        rememberWorkingAndVersion(report, report.documentId, "upload", user.getName());
        save(report);
        return report;
    }

    /** 业务层只认可该报告当前文件对应的编辑会话，不接受浏览器指派的结果文件。@author WangYunL */
    ReportRecords.Report complete(String id, String key, Authentication user) throws IOException {
        synchronized (data) {
            ReportRecords.Report report = requireWriter(id, user);
            if (key == null || key.trim().isEmpty()) {
                throw new ServiceException("缺少编辑会话标识");
            }
            if (report.completedEditorKeys.contains(key) || key.equals(report.lastEditorKey)) {
                return report;
            }
            Map<String, Object> saved = documents.editorStatus(key);
            Object status = saved.get("status");
            boolean sameOwner = user.getName().equals(saved.get(EDITOR_USERNAME));
            boolean sameDocument = report.documentId.equals(saved.get(EDITOR_DOCUMENT_ID));
            if (!sameOwner || !sameDocument || !Boolean.TRUE.equals(saved.get(EDITOR_EDIT))) {
                throw new ServiceException("编辑会话与当前报告文件或书写人不匹配");
            }
            boolean hasChanges = ReportStates.EDITOR_SAVED.equals(status);
            boolean unchanged = ReportStates.EDITOR_NO_CHANGES.equals(status) || ReportStates.EDITOR_UNCHANGED.equals(status);
            if (!hasChanges && !unchanged) {
                throw conflict("文档尚未完成最终保存，请等待编辑器回调");
            }
            if (hasChanges || Boolean.TRUE.equals(saved.get(EDITOR_PERSISTED))) {
                String resultId = (String) saved.get("newFileId");
                String expectedType = report.fileType == null ? documents.fileType(report.documentId) : report.fileType;
                if (resultId == null || !expectedType.equals(documents.fileType(resultId))) {
                    throw conflict("文档保存结果缺失或格式与当前报告不一致");
                }
                report.documentId = resultId;
                report.fileType = expectedType;
                report.status = ReportStates.WRITING;
                report.reviewComment = null;
                rememberWorkingAndVersion(report, report.documentId, "onlyoffice", user.getName());
            }
            report.lastEditorKey = key;
            report.completedEditorKeys.add(key);
            save(report);
            return report;
        }
    }

    Map<String, Object> detectorOptions(String id, Authentication user) throws IOException {
        ReportRecords.Report report = require(id, user);
        ReportRecords.Doctor doctor = SessionIdentity.isLocal(user) ? new ReportRecords.Doctor() : data.doctor(user.getName());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("available", report.ngs() && report.editable() && user.getName().equals(report.writerUsername)
            && doctor.signature != null);
        result.put("expectedFileId", report.documentId);
        result.put("expectedVersion", report.version);
        result.put("doctorName", doctor.name);
        return result;
    }

    ReportRecords.Report signDetector(String id, ReportController.SignDetector request,
                                                    Authentication user) throws IOException {
        synchronized (data) {
            ReportRecords.Report report = requireWriter(id, user);
            if (!report.ngs()) {
                throw new ServiceException("检测者签名适用于 NGS 报告");
            }
            verifyVersion(report, request);
            documents.requireEditorClosed(report.documentId);
            ReportRecords.Doctor doctor = signedDoctor(user, "检测者", true);
            byte[] signed = signer.signDetector(documents.read(report.documentId), doctor.signature, report.detectorImage,
                report.detectorLabel, report.reviewerLabel);
            report.documentId = documents.create(fileName(report), signed);
            report.detectorUsername = user.getName();
            report.detectorName = doctor.name;
            report.detectorImage = doctor.signature;
            report.status = ReportStates.WRITING;
            rememberWorkingAndVersion(report, report.documentId, "detector_signature", user.getName());
            save(report);
            return report;
        }
    }

    ReportRecords.Report submit(String id, ReportController.SignDetector request, Authentication user) throws IOException {
        synchronized (data) {
            ReportRecords.Report report = requireWriter(id, user);
            if (ReportStates.REJECTED.equals(report.status)) {
                throw conflict("驳回报告须先修改并保存，再重新送审");
            }
            if (request != null) {
                verifyVersion(report, request);
            }
            documents.requireEditorClosed(report.documentId);
            if (report.ngs()) {
                if (report.detectorImage == null) {
                    throw new ServiceException("请先写入检测者签名，再提交复核");
                }
                signer.validateDetector(documents.read(report.documentId), report.detectorImage,
                    report.detectorLabel, report.reviewerLabel);
            }
            report.submittedDocumentId = report.documentId;
            report.submittedVersion = report.currentVersion;
            report.preSubmitStatus = report.status;
            report.status = ReportStates.PENDING;
            report.reviewComment = null;
            recordAudit(report, "submit", user.getName(), null);
            save(report);
            return report;
        }
    }

    /** 尚未复核的送审由原书写人撤回，恢复送审前的可编辑状态。@author WangYunL */
    ReportRecords.Report withdrawSubmission(String id, Authentication user) throws IOException {
        synchronized (data) {
            ReportRecords.Report report = require(id, user);
            if (!user.getName().equals(report.writerUsername)) {
                throw ReportDocumentAccess.denied("仅报告书写人可以撤回送审");
            }
            if (!ReportStates.PENDING.equals(report.status)) {
                throw conflict("仅待复核报告可以撤回送审");
            }
            report.status = report.preSubmitStatus == null ? ReportStates.WRITING : report.preSubmitStatus;
            recordAudit(report, "withdraw_submission", user.getName(), null);
            report.submittedDocumentId = null;
            report.submittedVersion = 0;
            save(report);
            return report;
        }
    }

    ReportRecords.Report review(String id, ReportController.Review request,
                                             Authentication user) throws IOException {
        synchronized (data) {
            ReportRecords.Report report = requireReviewer(id, user);
            if (!ReportStates.PENDING.equals(report.status) && !ReportStates.WITHDRAWN.equals(report.status)) {
                throw conflict("仅待复核或撤回复核的报告可以处理");
            }
            report.reviewComment = text(request.comment, "复核意见", 1000, true);
            if (PASS.equals(request.decision)) {
                approve(report, user);
            } else if (REJECT.equals(request.decision)) {
                report.documentId = report.submittedDocumentId;
                report.currentVersion = report.submittedVersion;
                report.status = ReportStates.REJECTED;
                report.reviewerName = displayName(user);
            } else {
                throw new ServiceException("复核结论必须为通过或驳回");
            }
            if (report.reviewerUsername == null) {
                report.reviewerUsername = user.getName();
            }
            recordAudit(report, request.decision, user.getName(), report.reviewComment);
            save(report);
            return report;
        }
    }

    private void approve(ReportRecords.Report report, Authentication user) throws IOException {
        ReportRecords.Doctor doctor = signedDoctor(user, "复核者", report.ngs());
        if (report.ngs() && user.getName().equals(report.detectorUsername)) {
            throw ReportDocumentAccess.denied("检测者不能复核本人签名的 NGS 报告");
        }
        if (ReportStates.DOCX.equals(documents.fileType(report.submittedDocumentId))) {
            byte[] source = documents.read(report.submittedDocumentId);
            byte[] signed = report.ngs() ? signer.signReviewer(source, report.detectorImage, doctor.signature,
                report.detectorLabel, report.reviewerLabel)
                : templateWord.signReviewer(source, doctor, report.reviewerImage, report.reviewerLabel);
            if (signed != null) {
                report.documentId = documents.create(fileName(report), signed);
                rememberWorkingAndVersion(report, report.documentId, "review_signature", user.getName());
            } else {
                report.documentId = report.submittedDocumentId;
                report.currentVersion = report.submittedVersion;
            }
        }
        report.reviewerName = doctor.name;
        report.reviewerImage = doctor.signature;
        report.status = ReportStates.PASSED;
    }

    ReportRecords.Report withdraw(String id, Authentication user) throws IOException {
        synchronized (data) {
            ReportRecords.Report report = requireReviewer(id, user);
            if (!ReportStates.PASSED.equals(report.status)) {
                throw conflict("只有已复核报告可以撤回复核");
            }
            report.status = ReportStates.WITHDRAWN;
            recordAudit(report, "withdraw_review", user.getName(), null);
            save(report);
            return report;
        }
    }

    private void verifyVersion(ReportRecords.Report report, ReportController.SignDetector request) {
        boolean fileMatches = Objects.equals(report.documentId, request.expectedFileId);
        boolean versionMatches = Objects.equals(report.version, request.expectedVersion);
        if (!fileMatches || !versionMatches) {
            throw conflict("报告文件已变化，请重新打开并核对文档");
        }
    }

    private void recordAudit(ReportRecords.Report report, String action, String username, String comment) {
        ReportRecords.AuditEvent event = new ReportRecords.AuditEvent();
        event.action = action;
        event.status = report.status;
        event.username = username;
        event.documentId = report.documentId;
        event.comment = comment;
        event.createdAt = Instant.now();
        report.reviews.add(event);
    }

    ReportRecords.Report requireWriter(String id, Authentication user) throws IOException {
        ReportRecords.Report report = require(id, user);
        if (!user.getName().equals(report.writerUsername)) {
            throw ReportDocumentAccess.denied("该报告由指定书写人处理");
        }
        if (!report.editable()) {
            throw conflict("仅可编辑状态允许书写或送审");
        }
        return report;
    }

    private ReportRecords.Report requireReviewer(String id, Authentication user) throws IOException {
        ReportRecords.Report report = data.report(id);
        if (report.reviewerUsername != null && !user.getName().equals(report.reviewerUsername)) {
            throw ReportDocumentAccess.denied("该报告由指定复核人处理");
        }
        return report;
    }

    private boolean canRead(ReportRecords.Report report, Authentication user) {
        return ReportDocumentAccess.canRead(report, user.getName(), admin(user), authority(user, REVIEWER_ROLE));
    }

    private void assertSourceAccess(String documentId, Authentication user) throws IOException {
        if (documents.isInternal(documentId)
            || !access.canRead(documentId, user.getName(), admin(user), authority(user, REVIEWER_ROLE))) {
            throw ReportDocumentAccess.denied("报告原件须从通用文档库中已上传的文件建立");
        }
    }

    private void verifyAccount(String username, String expectedRole) {
        try {
            UserDetails account = users.loadUserByUsername(username);
            boolean valid = account.getAuthorities().stream().anyMatch(value ->
                expectedRole.equals(value.getAuthority()) || ADMIN_ROLE.equals(value.getAuthority()));
            if (!valid) {
                throw new ServiceException("指定账号没有所需的报告角色");
            }
        } catch (UsernameNotFoundException e) {
            throw new ServiceException("指定的报告人员账号不存在");
        }
    }

    private ReportRecords.Doctor signedDoctor(Authentication user, String role, boolean requireImage) throws IOException {
        // 本地工作区负责草稿，签名必须使用真实配置的报告人员账号。@author WangYunL
        if (SessionIdentity.isLocal(user)) {
            throw ReportDocumentAccess.denied("请使用已配置的医生账号执行报告签名");
        }
        ReportRecords.Doctor doctor = data.doctor(user.getName());
        if (requireImage && doctor.signature == null) {
            throw new ServiceException("请先在医生档案中配置" + role + "签名图片");
        }
        if (doctor.name == null) {
            doctor.name = user.getName();
        }
        return doctor;
    }

    private String displayName(Authentication user) throws IOException {
        String doctorName = data.doctor(user.getName()).name;
        return doctorName == null ? user.getName() : doctorName;
    }

    private void rememberWorkingAndVersion(ReportRecords.Report report, String documentId, String source,
                                           String username) throws IOException {
        if (!report.documentIds.contains(documentId)) {
            report.documentIds.add(documentId);
        }
        ReportRecords.Version version = new ReportRecords.Version();
        version.version = report.versions.size() + 1;
        version.source = source;
        version.creator = username;
        version.createdAt = Instant.now();
        version.documentId = documents.copy(documentId,
            report.title + "-V" + version.version + "." + documents.fileType(documentId));
        report.versions.add(version);
        report.currentVersion = version.version;
    }

    private void save(ReportRecords.Report report) throws IOException {
        report.version++;
        report.updatedAt = Instant.now();
        data.save(report);
    }

    private static String fileName(ReportRecords.Report report) {
        return report.title + ".docx";
    }

    static String text(String value, String label, int maxLength, boolean optional) {
        String trimmed = value == null ? "" : value.trim();
        if (trimmed.isEmpty() && optional) {
            return null;
        }
        if (trimmed.isEmpty() || trimmed.length() > maxLength || trimmed.codePoints().anyMatch(Character::isISOControl)) {
            throw new ServiceException(label + "为空、过长或包含控制字符");
        }
        return trimmed;
    }

    static String reportType(String value) {
        if (value == null || ReportStates.ORDINARY.equals(value)) {
            return ReportStates.ORDINARY;
        }
        if (ReportStates.NGS.equals(value)) {
            return value;
        }
        throw new ServiceException("报告类型必须为普通报告或 NGS 报告");
    }

    static boolean admin(Authentication user) {
        return authority(user, ADMIN_ROLE);
    }

    static boolean authority(Authentication user, String role) {
        return user.getAuthorities().stream().anyMatch(value -> role.equals(value.getAuthority()));
    }

    private static ResponseStatusException conflict(String reason) {
        return new ResponseStatusException(HttpStatus.CONFLICT, reason);
    }
}
