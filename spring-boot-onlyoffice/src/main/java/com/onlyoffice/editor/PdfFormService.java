package com.onlyoffice.editor;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onlyoffice.config.OnlyOfficeProperties;
import com.onlyoffice.document.storage.DocumentDigest;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.editor.form.PdfFormSources;
import com.onlyoffice.integration.documentserver.DocumentServerClient;
import com.onlyoffice.security.OnlyOfficeTokens;
import com.onlyoffice.security.SessionIdentity;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** 管理独立填写会话和本人提交记录。@author WangYunL */
@Service
public class PdfFormService {
    private static final Logger LOG = LoggerFactory.getLogger(PdfFormService.class);
    static final String FILL_FORM = "fillForm";
    private static final String FILLING = "FILLING";
    private static final String SUBMITTED = "SUBMITTED";
    private static final String FAILED = "FAILED";
    private static final String STATUS_FIELD = "status";
    private static final String FORCE_TYPE_FIELD = "forcesavetype";
    private static final String INCOMPLETE_PDF = "表单 PDF 下载不完整";
    private static final String FIELD_LIMIT_EXCEEDED = "表单字段超过大小限制";
    private static final String INVALID_FIELDS = "表单字段格式无效";
    private static final String NATIVE_FIELD = "nativeForm";
    private static final int FORCE_SAVE = 6;
    private static final int FORCE_FAILURE = 7;
    private static final int FORM_SUBMIT = 3;
    public static final int MAX_FIELD_BYTES = 1048576;
    private static final int COPY_BUFFER_SIZE = 16384;
    private static final Pattern SESSION_ID = Pattern.compile("[0-9a-f]{32}");
    private final PdfFormSources sources;
    private final EditorSessions sessions;
    private final EditorConfigBuilder configs;
    private final PdfFormStore records;
    private final DocumentServerClient documents;
    private final OnlyOfficeTokens tokens;
    private final OnlyOfficeProperties properties;
    private final ObjectMapper json;
    private final Path fallbackFont;

    PdfFormService(PdfFormSources sources, EditorSessions sessions, EditorConfigBuilder configs,
                   PdfFormStore records, DocumentServerClient documents, OnlyOfficeTokens tokens,
                   OnlyOfficeProperties properties, ObjectMapper json,
                   @Value("${onlyoffice.pdf-form-font:}") String configuredFont) {
        this.sources = sources;
        this.sessions = sessions;
        this.configs = configs;
        this.records = records;
        this.documents = documents;
        this.tokens = tokens;
        this.properties = properties;
        this.json = json;
        this.fallbackFont = fallbackFont(configuredFont);
    }

    /** 每一次填写有独立文档 key 和快照。@author WangYunL */
    public Map<String, Object> open(String fileId) throws IOException {
        LocalDocumentStore.Document source = sources.require(fileId);
        String owner = SessionIdentity.username();
        EditorSessions.Session session = sessions.open(source, false, FILL_FORM, owner);
        try {
            JsonNode form = PdfFormDocument.inspect(session.snapshot);
            session.nativePdfForm = form.path(NATIVE_FIELD).asBoolean();
            session.status = FILLING;
            Map<String, Object> config = session.nativePdfForm ? configs.build(session, owner) : new LinkedHashMap<>();
            config.put("key", session.key);
            config.put(NATIVE_FIELD, session.nativePdfForm);
            config.put("fields", form.path("fields"));
            config.put("sourceName", source.getName());
            return config;
        } catch (RuntimeException failure) {
            sessions.discardPreview(session);
            throw failure;
        }
    }

    public List<Map<String, Object>> list() {
        return records.list(currentOwner());
    }

    public Map<String, Object> status(String key) {
        String owner = SessionIdentity.username();
        EditorSessions.Session session = formSession(key);
        if (session != null && owner.equals(session.userName)) {
            synchronized (session) {
                return Collections.singletonMap(STATUS_FIELD, session.status);
            }
        }
        if (records.exists(currentOwner(), key)) {
            return Collections.singletonMap(STATUS_FIELD, SUBMITTED);
        }
        throw missing();
    }

    public Map<String, Object> detail(String id) throws IOException {
        Map<String, Object> record = requireRecord(id);
        record.put("fields", json.readTree(record.remove("fieldsJson").toString()));
        return record;
    }

    public byte[] result(String id) {
        byte[] pdf = records.pdf(currentOwner(), id);
        if (pdf == null) {
            throw missing();
        }
        return pdf;
    }

    public Map<String, Object> requireRecord(String id) {
        Map<String, Object> record = records.find(currentOwner(), id);
        if (record == null) {
            throw missing();
        }
        return record;
    }

    public Path preview(String id) {
        return ownedForm(id).snapshot;
    }

    /**
     * 将填写值写入原始表单快照的副本，提交成功后才关闭会话。
     *
     * @param id 本人填写会话标识
     * @param values 当前填写值
     * @param draftRevision 本次指定清理的个人草稿轮次，空字符串表示仅提交
     * @return 已生成的提交记录
     * @throws IOException 生成或读取提交件失败
     * @author WangYunL
     * @since 2026-12-19
     */
    public Map<String, Object> submit(String id, JsonNode values, String draftRevision) throws IOException {
        EditorSessions.Session session = ownedForm(id);
        if (session.nativePdfForm) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请在 ONLYOFFICE 填写器中提交此表单");
        }
        synchronized (session) {
            if (!session.finished) {
                if (!draftRevision.isEmpty()) {
                    requireDraftAccess(session);
                }
                Path pdf = reserveResult(session);
                session.saving = true;
                try {
                    JsonNode fields = PdfFormDocument.fill(session.snapshot, pdf, values, fallbackFont, false);
                    persist(session, DocumentDigest.sha256(session.ticket), fields, pdf, draftRevision);
                    session.status = SUBMITTED;
                    sessions.close(session);
                } finally {
                    session.saving = false;
                    removeResult(pdf);
                }
            }
        }
        return detail(id);
    }

    /**
     * 按当前登录身份核对填写会话归属。
     *
     * @param id 填写会话标识
     * @return 本人尚在有效期内的表单会话
     * @author WangYunL
     * @since 2026-12-19
     */
    public EditorSessions.Session ownedForm(String id) {
        EditorSessions.Session session = formSession(id);
        if (session == null || !SessionIdentity.username().equals(session.userName)) {
            throw missing();
        }
        return session;
    }

    /**
     * 取得本人会话锁后复核填写状态和来源读取权限，原生表单沿用编辑器回调。
     *
     * @param session 通过登录身份校验并已加锁的填写会话
     * @throws IOException 读取模板权限或文件信息失败
     * @author WangYunL
     * @since 2026-12-19
     */
    public void requireDraftAccess(EditorSessions.Session session) throws IOException {
        if (session.finished || formSession(session.key) != session) {
            throw missing();
        }
        if (session.nativePdfForm) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "个人草稿仅适用于普通 PDF 表单");
        }
        sources.require(session.document.getId());
    }

    /** 只将编辑器的原生提交回调写为结果，同一会话的重试返回原处理结果。@author WangYunL */
    public boolean callback(JsonNode posted, String ticket, String authorization) throws IOException {
        JsonNode payload = tokens.verifiedCallback(posted, authorization);
        String key = payload.path("key").asText();
        if (ticket == null || !SESSION_ID.matcher(ticket).matches() || !SESSION_ID.matcher(key).matches()) {
            return false;
        }
        EditorSessions.Session session = formSession(key);
        String hashedTicket = DocumentDigest.sha256(ticket);
        if (session == null) {
            return records.completed(key, hashedTicket);
        }
        if (!OnlyOfficeTokens.same(session.ticket, ticket)) {
            return false;
        }
        if (!session.nativePdfForm) {
            return false;
        }
        synchronized (session) {
            if (session.finished || payload.path(FORCE_TYPE_FIELD).asInt(-1) != FORM_SUBMIT) {
                return true;
            }
            int status = payload.path(STATUS_FIELD).asInt();
            if (status == FORCE_FAILURE) {
                session.status = FAILED;
            }
            if (status != FORCE_SAVE) {
                return true;
            }
            session.saving = true;
            try {
                storeSubmission(session, hashedTicket, payload);
                session.status = SUBMITTED;
                sessions.close(session);
                return true;
            } catch (IOException | RuntimeException failure) {
                session.status = FAILED;
                throw failure;
            } finally {
                session.saving = false;
            }
        }
    }

    private void storeSubmission(EditorSessions.Session session, String hashedTicket, JsonNode payload) throws IOException {
        Path pdf = reserveResult(session);
        try {
            documents.download(payload.path("url").asText(), (input, size) -> {
                try (OutputStream target = Files.newOutputStream(pdf)) {
                    long bytes = copyLimited(input, target, properties.maxFileSizeBytes());
                    if (size >= 0 && size != bytes) {
                        throw new IOException(INCOMPLETE_PDF);
                    }
                }
            });
            String fieldsUrl = payload.path("formsdataurl").asText();
            JsonNode fields = PdfFormDocument.readFields(pdf, fieldsUrl.isEmpty());
            if (!fieldsUrl.isEmpty()) {
                fields = readFieldData(fieldsUrl);
                JsonNode values = PdfFormDocument.nativeValues(session.snapshot, fields);
                if (!values.isEmpty()) {
                    // 8.3 可能将填入值单独交给回调，为下载件生成固定的可见页面。@author WangYunL
                    PdfFormDocument.fill(session.snapshot, pdf, values, fallbackFont, true);
                }
            }
            persist(session, hashedTicket, fields, pdf, "");
        } finally {
            removeResult(pdf);
        }
    }

    /**
     * 检查成品及字段体积，只有携带轮次的普通表单才进入草稿清理事务。
     *
     * @param session 填写会话
     * @param hashedTicket 回调凭据摘要
     * @param fields 已校验的提交字段
     * @param pdf 本次生成的提交件
     * @param draftRevision 本次提交要清理的草稿轮次，空字符串表示仅保存提交件
     * @throws IOException 序列化、大小检查或提交写入失败
     * @author WangYunL
     * @since 2026-12-19
     */
    private void persist(EditorSessions.Session session, String hashedTicket, JsonNode fields, Path pdf, String draftRevision)
        throws IOException {
        String serialized = json.writeValueAsString(fields);
        if (serialized.length() > MAX_FIELD_BYTES || Files.size(pdf) > properties.maxFileSizeBytes()) {
            throw new IOException(FIELD_LIMIT_EXCEEDED);
        }
        String owner = DocumentDigest.sha256(session.userName);
        if (draftRevision.isEmpty()) {
            records.insert(session, owner, hashedTicket, serialized, pdf);
        } else {
            records.insertAndRemoveDraft(session, owner, hashedTicket, serialized, pdf, draftRevision);
        }
    }

    private static Path reserveResult(EditorSessions.Session session) throws IOException {
        return Files.createFile(session.snapshot.resolveSibling(EditorSessions.newKey() + ".snapshot"));
    }

    private static void removeResult(Path pdf) {
        try {
            Files.deleteIfExists(pdf);
        } catch (IOException failure) {
            LOG.warn("表单暂存文件将在存储目录下次启动时清理");
        }
    }

    private JsonNode readFieldData(String url) throws IOException {
        try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            documents.download(url, (input, size) -> copyLimited(input, output, MAX_FIELD_BYTES));
            JsonNode parsed = json.readTree(output.toByteArray());
            // Docs 8.3 的提交产物使用 formsdata 对象包装字段数组。@author WangYunL
            JsonNode fields = parsed != null && parsed.isObject() ? parsed.path("formsdata") : parsed;
            if (fields == null || !fields.isArray()) {
                throw new IOException(INVALID_FIELDS);
            }
            return fields;
        }
    }

    public static long copyLimited(InputStream input, OutputStream output, long limit) throws IOException {
        byte[] buffer = new byte[COPY_BUFFER_SIZE];
        long total = 0;
        int count;
        while ((count = input.read(buffer)) != -1) {
            total += count;
            if (total > limit) {
                throw new IOException(FIELD_LIMIT_EXCEEDED);
            }
            output.write(buffer, 0, count);
        }
        return total;
    }

    private EditorSessions.Session formSession(String key) {
        EditorSessions.Session session = sessions.get(key);
        return session != null && FILL_FORM.equals(session.saveMode) ? session : null;
    }

    /**
     * 获取草稿与提交记录共用的账号范围。
     *
     * @return 当前登录账号的摘要标识
     * @author WangYunL
     * @since 2026-12-19
     */
    public static String currentOwner() {
        return DocumentDigest.sha256(SessionIdentity.username());
    }

    private static Path fallbackFont(String configured) {
        String windows = System.getenv("WINDIR");
        if (!configured.isEmpty()) {
            Path font = Paths.get(configured);
            return Files.isRegularFile(font) ? font : null;
        }
        if (windows != null) {
            Path font = Paths.get(windows, "Fonts", "simhei.ttf");
            return Files.isRegularFile(font) ? font : null;
        }
        return null;
    }

    private static ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "表单记录或填写会话不可用");
    }
}
