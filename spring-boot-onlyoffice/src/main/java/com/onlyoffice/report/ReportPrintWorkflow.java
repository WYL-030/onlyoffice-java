package com.onlyoffice.report;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/** 核对正式报告和快照，编排 PDF 获取与人工打印确认。@author WangYunL */
@Service
class ReportPrintWorkflow {
    private static final String APPROVED = "passed";
    private static final String PRINTED = "printed";
    private static final String UNPRINTED = "unprinted";
    private static final String PRINT_STATUS = "printStatus";
    private static final Pattern REQUEST_ID = Pattern.compile("[a-zA-Z0-9-]{16,64}");
    private static final List<String> PRINTABLE_TYPES = Collections.unmodifiableList(Arrays.asList("pdf", "doc", "docx"));

    private final ReportWorkflow reports;
    private final ReportDataStore data;
    private final ReportDocumentBridge documents;
    private final ReportPrintRecordStore records;

    ReportPrintWorkflow(ReportWorkflow reports, ReportDataStore data, ReportDocumentBridge documents,
                        ReportPrintRecordStore records) {
        this.reports = reports;
        this.data = data;
        this.documents = documents;
        this.records = records;
    }

    List<Map<String, Object>> list(String printStatus, Authentication user) throws IOException {
        if (printStatus != null && !PRINTED.equals(printStatus) && !UNPRINTED.equals(printStatus)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "打印状态必须为已打印或未打印");
        }
        synchronized (data) {
            List<Map<String, Object>> printable = new ArrayList<>();
            for (Map<String, Object> report : reports.list(user)) {
                if (!APPROVED.equals(report.get("status")) || report.get("documentId") == null) {
                    continue;
                }
                ReportPrintRecordStore.Record latest = records.latest((String) report.get("id"),
                    (String) report.get("documentId"), (Integer) report.get("currentVersion"));
                report.putAll(summary(latest));
                if (printStatus == null || printStatus.equals(report.get(PRINT_STATUS))) {
                    printable.add(report);
                }
            }
            return printable;
        }
    }

    Map<String, Object> context(String id, Authentication user) throws IOException {
        ReportRecords.Report report = requirePrintable(id, user);
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("reportId", report.id);
        context.put("fileId", report.documentId);
        context.put("version", report.version);
        context.put("reportVersionNo", report.currentVersion);
        context.put("title", report.title);
        return context;
    }

    /** 转换时不阻塞报告复核，返回前复核快照是否仍为正式文件。@author WangYunL */
    PrintFile file(String id, String fileId, Integer version, Authentication user) throws IOException {
        ReportRecords.Report report = requirePrintable(id, user);
        checkSnapshot(report, fileId, version);
        if (!PRINTABLE_TYPES.contains(documents.fileType(fileId))) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "报告打印仅支持 PDF、DOC 与 DOCX 文件");
        }
        byte[] pdf = documents.convertToPdf(fileId);
        checkSnapshot(requirePrintable(id, user), fileId, version);
        return new PrintFile(pdf, report.title);
    }

    /** 只接受人工打印确认，重试返回同一事实，旧窗口不能标记新文件。@author WangYunL */
    Map<String, Object> confirm(String id, ReportPrintController.Confirmation request, Authentication user)
        throws IOException {
        if (request.requestId == null || !REQUEST_ID.matcher(request.requestId).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "打印确认请求号应为 16 至 64 位字母、数字或短横线");
        }
        synchronized (data) {
            ReportRecords.Report report = requirePrintable(id, user);
            checkSnapshot(report, request.fileId, request.version);
            ReportPrintRecordStore.Record existing = records.find(report.id, request.requestId);
            if (existing == null) {
                ReportPrintRecordStore.Record created = new ReportPrintRecordStore.Record();
                created.reportId = report.id;
                created.fileId = report.documentId;
                created.reportVersionNo = report.currentVersion;
                created.requestId = request.requestId;
                created.operator = user.getName();
                created.confirmedAt = Instant.now();
                records.save(created);
                return summary(created);
            }
            if (!existing.matches(report.documentId, report.currentVersion) || !Objects.equals(existing.operator, user.getName())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "打印确认请求与原记录不一致");
            }
            return summary(existing);
        }
    }

    private ReportRecords.Report requirePrintable(String id, Authentication user) throws IOException {
        ReportRecords.Report report = reports.require(id, user);
        if (!APPROVED.equals(report.status) || report.documentId == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "仅复核通过的正式报告可以打印");
        }
        return report;
    }

    private static void checkSnapshot(ReportRecords.Report report, String fileId, Integer version) {
        if (!Objects.equals(report.documentId, fileId) || !Objects.equals(report.version, version)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "报告文件或版本已变化，请关闭后重新打开打印");
        }
    }

    private Map<String, Object> summary(ReportPrintRecordStore.Record record) throws IOException {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put(PRINT_STATUS, record == null ? UNPRINTED : PRINTED);
        if (record != null) {
            String name = data.doctor(record.operator).name;
            result.put("printTime", record.confirmedAt);
            result.put("printOperatorId", record.operator);
            result.put("printOperator", name == null ? record.operator : name);
        }
        return result;
    }

    /** 控制层生成内联 PDF 响应所需的文件和标题。@author WangYunL */
    static final class PrintFile {
        final byte[] pdf;
        final String title;

        PrintFile(byte[] pdf, String title) {
            this.pdf = pdf;
            this.title = title;
        }
    }
}
