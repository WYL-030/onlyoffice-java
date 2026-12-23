package com.onlyoffice.editor;

import com.onlyoffice.document.storage.DocumentDigest;
import com.onlyoffice.editor.form.PdfFormDraftStore;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** PDF、字段和回调凭证摘要通过同一次 JDBC 写入提交。@author WangYunL */
@Repository
class PdfFormStore {
    private static final String ENTRY = "form_key, source_id, form_name, submitted_at";
    private static final String TABLE = " FROM oo_pdf_form_submission WHERE ";
    private static final String OWNER_AND_ID = "user_key = ? AND form_key = ?";
    private final JdbcTemplate jdbc;
    private final PdfFormDraftStore drafts;

    /**
     * 装配同一数据源下的提交记录和个人草稿存储。
     *
     * @param jdbc 工作台数据库访问模板
     * @param drafts 个人表单草稿存储
     * @author WangYunL
     * @since 2026-12-19
     */
    PdfFormStore(JdbcTemplate jdbc, PdfFormDraftStore drafts) {
        this.jdbc = jdbc;
        this.drafts = drafts;
    }

    List<Map<String, Object>> list(String owner) {
        return jdbc.query("SELECT " + ENTRY + TABLE + "user_key = ? ORDER BY submitted_at DESC, form_key",
            (result, index) -> entry(result), owner);
    }

    Map<String, Object> find(String owner, String key) {
        return jdbc.query("SELECT " + ENTRY + ", field_json" + TABLE + OWNER_AND_ID, result -> {
            if (!result.next()) {
                return null;
            }
            Map<String, Object> row = entry(result);
            row.put("fieldsJson", result.getString("field_json"));
            return row;
        }, owner, key);
    }

    boolean exists(String owner, String key) {
        return Boolean.TRUE.equals(jdbc.query("SELECT form_key" + TABLE + OWNER_AND_ID,
            result -> { return result.next(); }, owner, key));
    }

    byte[] pdf(String owner, String key) {
        return jdbc.query("SELECT pdf_content" + TABLE + OWNER_AND_ID,
            result -> result.next() ? result.getBytes(1) : null, owner, key);
    }

    boolean completed(String key, String hashedTicket) {
        return Boolean.TRUE.equals(jdbc.query("SELECT form_key" + TABLE + "form_key = ? AND ticket_hash = ?",
            result -> { return result.next(); }, key, hashedTicket));
    }

    void insert(EditorSessions.Session session, String owner, String hashedTicket, String fields, Path pdf) throws IOException {
        long length = Files.size(pdf);
        try (InputStream content = Files.newInputStream(pdf); StringReader values = new StringReader(fields)) {
            jdbc.update(connection -> {
                PreparedStatement statement = connection.prepareStatement("INSERT INTO oo_pdf_form_submission ("
                    + ENTRY + ", ticket_hash, user_key, field_json, pdf_content) VALUES (?, ?, ?, ?, ?, ?, ?, ?)");
                statement.setString(1, session.key);
                statement.setString(2, session.document.getId());
                statement.setString(3, session.document.getName());
                statement.setLong(4, Instant.now().toEpochMilli());
                statement.setString(5, hashedTicket);
                statement.setString(6, owner);
                statement.setCharacterStream(7, values, fields.length());
                statement.setBinaryStream(8, content, length);
                return statement;
            });
        }
    }

    /**
     * 在一个数据库事务内保存提交件并按模板、账号、摘要及轮次移除草稿。
     * 草稿冲突时整个事务回滚，填写会话可继续核对和重试。
     *
     * @param session 当前填写会话
     * @param owner 提交人账号摘要
     * @param hashedTicket 回调凭据摘要
     * @param fields 已校验的提交字段 JSON
     * @param pdf 本次生成的提交件路径
     * @param draftRevision 用户明确指定的草稿轮次
     * @throws IOException 读取提交文件或核对来源摘要失败
     * @author WangYunL
     * @since 2026-12-19
     */
    @Transactional(rollbackFor = Exception.class)
    public void insertAndRemoveDraft(EditorSessions.Session session, String owner, String hashedTicket, String fields,
                                     Path pdf, String draftRevision) throws IOException {
        insert(session, owner, hashedTicket, fields, pdf);
        drafts.remove(owner, session.document.getId(), draftRevision, DocumentDigest.sha256(session.snapshot));
    }

    private Map<String, Object> entry(ResultSet result) throws SQLException {
        Map<String, Object> row = new LinkedHashMap<>(6);
        row.put("id", result.getString("form_key"));
        row.put("sourceId", result.getString("source_id"));
        row.put("name", result.getString("form_name"));
        row.put("submittedAt", Instant.ofEpochMilli(result.getLong("submitted_at")));
        return row;
    }
}
