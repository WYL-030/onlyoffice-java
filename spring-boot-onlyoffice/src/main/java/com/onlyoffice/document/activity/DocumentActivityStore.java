package com.onlyoffice.document.activity;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** 使用通用 SQL 按登录身份分别保存收藏和最近打开信息。@author WangYunL */
@Repository
public class DocumentActivityStore {
    private static final String SELECT_FAVORITES = "SELECT document_id FROM oo_document_activity WHERE user_key = ? AND favorite = 1";
    private static final String SELECT_RECENT = "SELECT document_id FROM oo_document_activity WHERE user_key = ?"
        + " AND opened_at IS NOT NULL ORDER BY opened_at DESC, document_id";
    private static final String INSERT = "INSERT INTO oo_document_activity (user_key, document_id, favorite, opened_at) VALUES (?, ?, ?, ?)";
    private static final String UPDATE_FAVORITE = "UPDATE oo_document_activity SET favorite = ? WHERE user_key = ? AND document_id = ?";
    private static final String UPDATE_OPENED = "UPDATE oo_document_activity SET opened_at = CASE"
        + " WHEN opened_at IS NULL OR opened_at < ? THEN ? ELSE opened_at END WHERE user_key = ? AND document_id = ?";
    private static final int MAX_RECENT = 50;
    private static final char[] HEX = "0123456789abcdef".toCharArray();
    private final JdbcTemplate jdbc;

    DocumentActivityStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 账号键保持同样的字符比较语义，避免依赖数据库排序规则。@author WangYunL */
    public static String accountKey(String account) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(account.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(64);
            for (byte value : digest) {
                hex.append(HEX[(value & 0xff) >>> 4]).append(HEX[value & 0x0f]);
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException("Java 运行时缺少 SHA-256", failure);
        }
    }

    List<String> favorites(String account) {
        return jdbc.queryForList(SELECT_FAVORITES, String.class, accountKey(account));
    }

    List<String> recent(String account, Set<String> readable) {
        return jdbc.query(connection -> {
            PreparedStatement statement = connection.prepareStatement(SELECT_RECENT);
            statement.setString(1, accountKey(account));
            return statement;
        }, result -> {
            List<String> files = new ArrayList<>(MAX_RECENT);
            while (files.size() < MAX_RECENT && result.next()) {
                String id = result.getString(1);
                if (readable.contains(id)) {
                    files.add(id);
                }
            }
            return files;
        });
    }

    /** 首次打开和收藏并发时以主键合并，各自更新自己的字段。@author WangYunL */
    void favorite(String account, String documentId, boolean favorite) {
        String user = accountKey(account);
        int value = favorite ? 1 : 0;
        if (jdbc.update(UPDATE_FAVORITE, value, user, documentId) != 0 || !favorite) {
            return;
        }
        try {
            jdbc.update(INSERT, user, documentId, value, null);
        } catch (DuplicateKeyException ignored) {
            jdbc.update(UPDATE_FAVORITE, value, user, documentId);
        }
    }

    void opened(String account, String documentId, long timestamp) {
        String user = accountKey(account);
        if (jdbc.update(UPDATE_OPENED, timestamp, timestamp, user, documentId) != 0) {
            return;
        }
        try {
            jdbc.update(INSERT, user, documentId, 0, timestamp);
        } catch (DuplicateKeyException ignored) {
            jdbc.update(UPDATE_OPENED, timestamp, timestamp, user, documentId);
        }
    }
}
