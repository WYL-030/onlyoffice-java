package com.onlyoffice.document.share;

import com.fasterxml.jackson.annotation.JsonIgnore;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 分享记录使用三库可执行的 SQL，明文凭证不写入数据库。@author WangYunL */
@Repository
class DocumentShareStore {
    private static final String FIELDS = "share_id, document_id, display_name, watermark_text, download_allowed, created_at, expires_at, revoked_at, access_code_hash";
    private static final String TABLE = " FROM oo_document_share";
    private static final String ACTIVE = " revoked_at IS NULL AND expires_at > ?";
    private static final String OWN_BATCH = " WHERE user_key = :owner AND share_id IN (:ids)";
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;

    DocumentShareStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        named = new NamedParameterJdbcTemplate(jdbc);
    }

    List<Entry> list(String owner) {
        return jdbc.query("SELECT " + FIELDS + TABLE + " WHERE user_key = ? ORDER BY created_at DESC, share_id", this::entry, owner);
    }

    void insert(String owner, String digest, Entry entry) {
        jdbc.update("INSERT INTO oo_document_share (token_hash, user_key, " + FIELDS + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, NULL, ?)",
            digest, owner, entry.id, entry.fileId, entry.name, entry.watermark, entry.downloadAllowed ? 1 : 0,
            entry.createdAt.toEpochMilli(), entry.expiresAt.toEpochMilli(), entry.accessCodeHash);
    }

    Entry findActive(String digest, Instant now) {
        return jdbc.query("SELECT " + FIELDS + TABLE + " WHERE token_hash = ? AND" + ACTIVE,
            result -> result.next() ? entry(result, 0) : null, digest, now.toEpochMilli());
    }

    boolean revoke(String owner, String id, Instant now) {
        return jdbc.update("UPDATE oo_document_share SET revoked_at = COALESCE(revoked_at, ?) WHERE share_id = ? AND user_key = ?",
            now.toEpochMilli(), id, owner) != 0;
    }

    /** 在同一事务中锁定并验证整批所有权，已撤销条目保留原撤销时间。@author WangYunL */
    @Transactional(rollbackFor = Exception.class)
    public boolean revokeBatch(String owner, Set<String> ids, Instant now) {
        MapSqlParameterSource arguments = new MapSqlParameterSource("owner", owner)
            .addValue("ids", ids).addValue("revokedAt", now.toEpochMilli());
        List<String> owned = named.queryForList("SELECT share_id" + TABLE + OWN_BATCH + " ORDER BY share_id FOR UPDATE", arguments, String.class);
        if (owned.size() != ids.size()) {
            return false;
        }
        named.update("UPDATE oo_document_share SET revoked_at = :revokedAt" + OWN_BATCH + " AND revoked_at IS NULL", arguments);
        return true;
    }

    Set<String> activeIds(Instant now) {
        return new HashSet<>(jdbc.queryForList("SELECT share_id" + TABLE + " WHERE" + ACTIVE, String.class, now.toEpochMilli()));
    }

    private Entry entry(ResultSet row, int index) throws SQLException {
        long revoked = row.getLong("revoked_at");
        Instant revokedAt = row.wasNull() ? null : Instant.ofEpochMilli(revoked);
        return new Entry(row.getString("share_id"), row.getString("document_id"), row.getString("display_name"),
            row.getString("watermark_text"), row.getInt("download_allowed") != 0,
            Instant.ofEpochMilli(row.getLong("created_at")), Instant.ofEpochMilli(row.getLong("expires_at")), revokedAt,
            row.getString("access_code_hash"));
    }

    /** 仅向链接管理员返回管理字段。接收页面使用更小的响应对象。@author WangYunL */
    static final class Entry {
        private final String id;
        private final String fileId;
        private final String name;
        private final String watermark;
        private final boolean downloadAllowed;
        private final Instant createdAt;
        private final Instant expiresAt;
        private final Instant revokedAt;
        @JsonIgnore
        final String accessCodeHash;

        Entry(String id, String fileId, String name, String watermark, boolean downloadAllowed, Instant createdAt,
              Instant expiresAt, Instant revokedAt, String accessCodeHash) {
            this.id = id;
            this.fileId = fileId;
            this.name = name;
            this.watermark = watermark;
            this.downloadAllowed = downloadAllowed;
            this.createdAt = createdAt;
            this.expiresAt = expiresAt;
            this.revokedAt = revokedAt;
            this.accessCodeHash = accessCodeHash;
        }

        public String getId() { return id; }
        public String getFileId() { return fileId; }
        public String getName() { return name; }
        public String getWatermark() { return watermark; }
        public boolean isDownloadAllowed() { return downloadAllowed; }
        public Instant getCreatedAt() { return createdAt; }
        public Instant getExpiresAt() { return expiresAt; }
        public Instant getRevokedAt() { return revokedAt; }
        public boolean isAccessCodeRequired() { return accessCodeHash != null; }
    }
}
