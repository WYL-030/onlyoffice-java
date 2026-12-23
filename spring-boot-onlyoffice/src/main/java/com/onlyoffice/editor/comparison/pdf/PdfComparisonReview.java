package com.onlyoffice.editor.comparison.pdf;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.storage.DocumentDigest;
import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.editor.comparison.ComparisonReviewStore;
import com.onlyoffice.report.ReportDocumentAccess;
import com.onlyoffice.security.SessionIdentity;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** PDF 复核使用有序的文件快照和个人账号，沿用已有复核记录存储。@author WangYunL */
@Service
final class PdfComparisonReview {
    private static final long MAX_PDF_BYTES = 48L * 1024 * 1024;
    private static final int MAX_PAGE = 200;
    private static final int MAX_BATCH = MAX_PAGE * 2;
    private static final int SECOND_PART = 2;
    private static final String EMPTY_PAIR = "pdf-0-0";
    private static final String REVIEWED = "reviewed";
    private static final Pattern PROOF = Pattern.compile("([0-9a-f]{64})\\.([A-Za-z0-9_-]{43})");
    private static final Pattern CHANGE = Pattern.compile("pdf-(0|[1-9][0-9]{0,2})-(0|[1-9][0-9]{0,2})");
    private final LocalDocumentStore documents;
    private final ReportDocumentAccess reports;
    private final ComparisonReviewStore store;
    private final SecretKeySpec proofKey;

    PdfComparisonReview(LocalDocumentStore documents, ReportDocumentAccess reports, ComparisonReviewStore store) {
        this.documents = documents;
        this.reports = reports;
        this.store = store;
        byte[] secret = new byte[32];
        new SecureRandom().nextBytes(secret);
        proofKey = new SecretKeySpec(secret, "HmacSHA256");
    }

    /** 凭据和返回字节来自同一份完整 PDF 快照，旧凭据仅限当前账号验证。@author WangYunL */
    Snapshot capture(String id) throws IOException {
        LocalDocumentStore.Document source = requirePdf(id);
        requireSize(source.getSize());
        Path copy = documents.snapshot(source, UUID.randomUUID().toString().replace("-", ""));
        boolean ready = false;
        try {
            requireSize(Files.size(copy));
            String digest = DocumentDigest.sha256(copy);
            Snapshot snapshot = new Snapshot(copy, digest + "." + signature(id, digest));
            ready = true;
            return snapshot;
        } finally {
            if (!ready) {
                Files.deleteIfExists(copy);
            }
        }
    }

    List<String> list(JsonNode body) throws IOException {
        String scope = scope(body);
        try {
            return store.list(user(), scope);
        } catch (BadSqlGrammarException failure) {
            throw unavailable(failure);
        }
    }

    void set(JsonNode body) throws IOException {
        String change = body.path("changeId").asText();
        if (!body.path(REVIEWED).isBoolean() || !validPair(change)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "PDF 核对页对无效");
        }
        String scope = scope(body);
        try {
            store.set(user(), scope, change, body.path(REVIEWED).asBoolean());
        } catch (BadSqlGrammarException failure) {
            throw unavailable(failure);
        }
    }

    /** 校验全部页对后一次提交，失败时不写入部分清单。@author WangYunL */
    void setBatch(JsonNode body) throws IOException {
        JsonNode selection = body.path("changeIds");
        if (!body.path(REVIEWED).isBoolean() || !selection.isArray() || selection.isEmpty() || selection.size() > MAX_BATCH) {
            throw invalidBatch();
        }
        Set<String> changes = new LinkedHashSet<>();
        for (JsonNode item : selection) {
            String change = item.asText();
            if (!item.isTextual() || !validPair(change) || !changes.add(change)) {
                throw invalidBatch();
            }
        }
        boolean reviewed = body.path(REVIEWED).asBoolean();
        Map<String, List<String>> groups = Collections.singletonMap(scope(body), new ArrayList<>(changes));
        String account = user();
        try {
            try {
                store.setBatch(account, groups, reviewed);
            } catch (DuplicateKeyException duplicate) {
                // 其他客户端可能已写入同一页对，按当前记录重新计算一次。@author WangYunL
                store.setBatch(account, groups, reviewed);
            }
        } catch (BadSqlGrammarException failure) {
            throw unavailable(failure);
        }
    }

    static boolean validPair(String change) {
        Matcher pair = CHANGE.matcher(change);
        return pair.matches() && !EMPTY_PAIR.equals(change) && Integer.parseInt(pair.group(1)) <= MAX_PAGE
            && Integer.parseInt(pair.group(SECOND_PART)) <= MAX_PAGE;
    }

    private static ResponseStatusException invalidBatch() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "PDF 批量核对页对无效");
    }

    String scope(JsonNode body) throws IOException {
        String original = body.path("originalId").asText();
        String revised = body.path("revisedId").asText();
        requirePdf(original);
        requirePdf(revised);
        return DocumentDigest.sha256("pdf-page-review-v1\n" + original + '\n'
            + verifiedDigest(original, body.path("originalProof").asText()) + '\n'
            + revised + '\n' + verifiedDigest(revised, body.path("revisedProof").asText()));
    }

    private String verifiedDigest(String id, String proof) {
        Matcher parts = PROOF.matcher(proof);
        if (parts.matches()) {
            String expected = signature(id, parts.group(1));
            if (MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII), parts.group(SECOND_PART).getBytes(StandardCharsets.US_ASCII))) {
                return parts.group(1);
            }
        }
        throw new ResponseStatusException(HttpStatus.CONFLICT, "PDF 比较快照凭据已失效，请重新打开比较");
    }

    private String signature(String id, String digest) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(proofKey);
            String value = user() + '\n' + id + '\n' + digest;
            return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(value.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("无法生成 PDF 比较快照凭据", failure);
        }
    }

    private LocalDocumentStore.Document requirePdf(String id) throws IOException {
        LocalDocumentStore.Document source = documents.require(id);
        SessionIdentity.requireRead(reports, id, source.isInternal());
        if (source.format() != DocumentFormat.PDF) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "PDF 核对仅支持 PDF 来源");
        }
        return source;
    }

    private static void requireSize(long bytes) {
        if (bytes > MAX_PDF_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "PDF 比较来源最多支持 48 MiB");
        }
    }

    static String user() {
        return DocumentDigest.sha256(SessionIdentity.username());
    }

    private static ResponseStatusException unavailable(Exception failure) {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "PDF 核对记录暂不可用，请检查数据库的核对进度脚本", failure);
    }

    /** 下载结束后回收快照，凭据不承担文件下载权限。@author WangYunL */
    static final class Snapshot implements AutoCloseable {
        final Path file;
        final String proof;

        Snapshot(Path file, String proof) {
            this.file = file;
            this.proof = proof;
        }

        @Override
        public void close() throws IOException {
            Files.deleteIfExists(file);
        }
    }
}
