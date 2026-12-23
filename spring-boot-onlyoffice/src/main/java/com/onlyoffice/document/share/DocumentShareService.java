package com.onlyoffice.document.share;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.conversion.ConversionService;
import com.onlyoffice.document.storage.DocumentDigest;
import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.pdf.copy.PdfCopyService;
import com.onlyoffice.report.ReportDocumentAccess;
import com.onlyoffice.security.SessionIdentity;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** 管理普通文件的分享授权，访客只访问分享时生成的 PDF。@author WangYunL */
@Service
class DocumentShareService {
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]{43}");
    private static final Pattern WATERMARK_MARKUP = Pattern.compile("[<>\\p{Cc}\\p{Cf}]");
    private static final int TOKEN_BYTES = 32;
    private static final int MAX_WATERMARK = 32;
    private final SecureRandom random = new SecureRandom();
    private final LocalDocumentStore documents;
    private final ReportDocumentAccess reportAccess;
    private final ConversionService conversion;
    private final DocumentShareStore records;
    private final DocumentShareArtifacts artifacts;
    private final DocumentSharePdf nativePdf;

    DocumentShareService(LocalDocumentStore documents, ReportDocumentAccess reportAccess, ConversionService conversion,
                         DocumentShareStore records, DocumentShareArtifacts artifacts, DocumentSharePdf nativePdf) {
        this.documents = documents;
        this.reportAccess = reportAccess;
        this.conversion = conversion;
        this.records = records;
        this.artifacts = artifacts;
        this.nativePdf = nativePdf;
    }

    /** 回收状态在读取时计算，撤销和到期记录继续使用各自的原有规则。@author WangYunL */
    List<ShareView> list() throws IOException {
        List<DocumentShareStore.Entry> entries = records.list(ownerKey());
        if (entries.isEmpty()) {
            return Collections.emptyList();
        }
        Set<String> trashed = documents.trashed().stream().map(LocalDocumentStore.Document::getId).collect(Collectors.toSet());
        return entries.stream().map(entry -> new ShareView(entry, trashed.contains(entry.getFileId()))).collect(Collectors.toList());
    }

    /** 保持原分享字段平铺，另外提供当前源文件回收提示。@author WangYunL */
    static final class ShareView {
        @JsonUnwrapped
        public final DocumentShareStore.Entry entry;
        public final boolean sourceInTrash;

        ShareView(DocumentShareStore.Entry entry, boolean sourceInTrash) {
            this.entry = entry;
            this.sourceInTrash = sourceInTrash;
        }
    }

    List<LocalDocumentStore.Document> sources() throws IOException {
        Set<String> managed = reportAccess.managedDocumentIds();
        return documents.list().stream().filter(file -> shareable(file) && !managed.contains(file.getId()))
            .collect(Collectors.toList());
    }

    /** 固定时长从 PDF 生成后计算，指定截止时间在生成前后均验证。@author WangYunL */
    Map<String, Object> create(JsonNode request) throws IOException {
        LocalDocumentStore.Document source = documents.require(request.path("fileId").textValue());
        SessionIdentity.requireRead(reportAccess, source.getId(), source.isInternal());
        requireOrdinary(source);
        DocumentShareExpiry expiry = DocumentShareExpiry.read(request, Instant.now());
        String watermark = watermarkText(request.path("watermark"));
        JsonNode download = request.path("downloadAllowed");
        if (!download.isMissingNode() && !download.isBoolean()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择是否允许下载");
        }
        JsonNode protection = request.path("requireAccessCode");
        if (!protection.isMissingNode() && !protection.isBoolean()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择是否启用访问口令");
        }
        String accessCode = protection.asBoolean(false) ? DocumentShareAccessCode.generate(random) : null;
        if (source.format() == DocumentFormat.PDF) {
            Instant expected = PdfCopyService.sourceVersion(request.path("sourceUpdatedAt").asText());
            try (PdfCopyService.Download pdf = nativePdf.prepare(source.getId(), expected, watermark)) {
                return publish(source, expiry, watermark, download.asBoolean(false), accessCode,
                    target -> Files.move(pdf.file, target, StandardCopyOption.ATOMIC_MOVE));
            }
        }
        try (ConversionService.Result pdf = conversion.documentToSharedPdf(source, DocumentShareWatermark.create(watermark))) {
            return publish(source, expiry, watermark, download.asBoolean(false), accessCode, pdf::moveTo);
        }
    }

    /** Office 转换和原始 PDF 使用相同的分享授权及原子登记流程。@author WangYunL */
    private Map<String, Object> publish(LocalDocumentStore.Document source, DocumentShareExpiry expiry, String watermark,
                                        boolean download, String accessCode, DocumentShareArtifacts.ArtifactMove pdf) throws IOException {
        Instant now = Instant.now();
        Instant expiresAt = expiry.resolve(now);
        byte[] entropy = new byte[TOKEN_BYTES];
        random.nextBytes(entropy);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(entropy);
        String accessCodeHash = accessCode == null ? null : DocumentDigest.sha256(accessCode);
        DocumentShareStore.Entry entry = new DocumentShareStore.Entry(UUID.randomUUID().toString(), source.getId(),
            source.getName(), watermark, download, now, expiresAt, null, accessCodeHash);
        synchronized (reportAccess.writeLock()) {
            requireOrdinary(documents.require(source.getId()));
            artifacts.publish(ownerKey(), DocumentDigest.sha256(token), entry, pdf);
        }
        Map<String, Object> response = new LinkedHashMap<>(3);
        response.put("share", entry);
        response.put("token", token);
        if (accessCode != null) {
            response.put("accessCode", accessCode);
        }
        return response;
    }

    void revoke(String id) {
        if (!records.revoke(ownerKey(), id, Instant.now())) {
            throw missing();
        }
    }

    /** 混入未知或不属于本人的记录时整批不更改。@author WangYunL */
    void revokeBatch(JsonNode input) {
        Set<String> ids = DocumentShareBatchIds.read(input.path("ids"));
        if (!records.revokeBatch(ownerKey(), ids, Instant.now())) {
            throw missing();
        }
    }

    /** 每次获取元数据或 PDF 都检查实时有效期、撤销和源文件范围。@author WangYunL */
    DocumentShareStore.Entry active(String token, String accessCode) throws IOException {
        if (token == null || !TOKEN.matcher(token).matches()) {
            throw missing();
        }
        DocumentShareStore.Entry entry = records.findActive(DocumentDigest.sha256(token), Instant.now());
        if (entry == null || !Files.isRegularFile(artifacts.path(entry.getId()), LinkOption.NOFOLLOW_LINKS)) {
            throw missing();
        }
        LocalDocumentStore.Document source = documents.require(entry.getFileId());
        if (!shareable(source) || reportAccess.isManagedDocument(source.getId())) {
            throw missing();
        }
        DocumentShareAccessCode.require(entry.accessCodeHash, accessCode);
        return entry;
    }

    private void requireOrdinary(LocalDocumentStore.Document source) throws IOException {
        if (source.isInternal() || reportAccess.isManagedDocument(source.getId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "报告与内部文件请沿用业务流程");
        }
        if (!shareable(source)) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "分享支持 DOCX、XLSX、PPTX 和 PDF");
        }
    }

    private static boolean shareable(LocalDocumentStore.Document file) {
        return !file.isInternal() && (file.isEditable() || file.format() == DocumentFormat.PDF);
    }

    private static String ownerKey() {
        return DocumentDigest.sha256(SessionIdentity.username());
    }

    private static String watermarkText(JsonNode node) {
        String text = node.asText("").trim();
        boolean tooLongOrEmpty = text.isEmpty() || text.length() > MAX_WATERMARK;
        if (!node.isTextual() || tooLongOrEmpty || WATERMARK_MARKUP.matcher(text).find()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请输入 1 至 32 个可显示字符作为水印");
        }
        return text;
    }

    private static ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "分享不存在、已撤销或已到期");
    }
}
