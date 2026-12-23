package com.onlyoffice.editor.comparison;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/** 保存每个账号的最近 Word 比较，SQL 兼容 H2、MySQL 和 Oracle。@author WangYunL */
@Repository
class ComparisonRecentStore {
    private static final int MAX_RECENT = 30;
    private static final int ORACLE_INVALID_IDENTIFIER = 904;
    private static final String MISSING_COLUMN = "42S22";
    private static final String KEY_SCOPE = " WHERE user_key = ? AND pair_key = ?";
    static final int MAX_PINNED = 12;
    private static final String SELECT = "SELECT pair_key, original_file_id, original_revision_id, revised_file_id, revised_revision_id, opened_at";
    private static final String USER_SCOPE = " FROM oo_comparison_recent WHERE user_key = ?";
    private static final String RECENCY = " opened_at DESC, pair_key";
    private static final String FIND = SELECT + ", pinned_at" + USER_SCOPE
        + " ORDER BY CASE WHEN pinned_at IS NULL THEN 1 ELSE 0 END, pinned_at DESC," + RECENCY;
    private static final String FIND_UNPINNED = SELECT + USER_SCOPE + " AND pinned_at IS NULL ORDER BY" + RECENCY;
    private static final String LEGACY_FIND = SELECT + USER_SCOPE + " ORDER BY" + RECENCY;
    private static final String UPDATE = "UPDATE oo_comparison_recent SET opened_at = CASE WHEN opened_at < ? THEN ? ELSE opened_at END"
        + KEY_SCOPE;
    private static final String INSERT = "INSERT INTO oo_comparison_recent"
        + " (user_key, pair_key, original_file_id, original_revision_id, revised_file_id, revised_revision_id, opened_at)"
        + " VALUES (?, ?, ?, ?, ?, ?, ?)";
    private static final String REMOVE = "DELETE FROM oo_comparison_recent" + KEY_SCOPE;
    private static final String TRIM = "DELETE FROM oo_comparison_recent WHERE user_key = ?"
        + " AND (opened_at < ? OR (opened_at = ? AND pair_key > ?))";
    private static final String TRIM_UNPINNED = TRIM + " AND pinned_at IS NULL";
    private static final String POSITION_KEYS = "SELECT pair_key FROM oo_comparison_recent WHERE user_key = ?"
        + " AND position_change_id IS NOT NULL AND position_fingerprint IS NOT NULL";
    private static final String POSITION = "SELECT position_change_id, position_fingerprint FROM oo_comparison_recent" + KEY_SCOPE;
    private static final String SAVE_POSITION = "UPDATE oo_comparison_recent SET position_change_id = ?, position_fingerprint = ?" + KEY_SCOPE;
    private final JdbcTemplate jdbc;

    ComparisonRecentStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    List<Row> list(String user) {
        try {
            return find(user, FIND, MAX_RECENT + MAX_PINNED, true);
        } catch (BadSqlGrammarException unavailable) {
            // 外部数据库完成置顶迁移之前仍可读取普通最近记录。@author WangYunL
            requireMissingPinColumn(unavailable);
            return find(user, LEGACY_FIND, MAX_RECENT, false);
        }
    }

    private List<Row> find(String user, String sql, int limit, boolean pinColumn) {
        return jdbc.query(connection -> {
            PreparedStatement statement = connection.prepareStatement(sql);
            statement.setString(1, user);
            statement.setMaxRows(limit);
            return statement;
        }, result -> {
            List<Row> rows = new ArrayList<>(limit);
            while (result.next() && rows.size() < limit) {
                ComparisonSelection selection = new ComparisonSelection(result.getString("original_file_id"),
                    result.getString("original_revision_id"), result.getString("revised_file_id"), result.getString("revised_revision_id"));
                Boolean pinned = pinColumn ? result.getObject("pinned_at") != null : null;
                rows.add(new Row(result.getString("pair_key"), selection, result.getLong("opened_at"), pinned));
            }
            return rows;
        });
    }

    /** 有序关系按主键合并，重复打开在并发时也保留最新记录时间。@author WangYunL */
    void opened(String user, ComparisonSelection selection, long time) {
        String key = selection.pairKey();
        if (jdbc.update(UPDATE, time, time, user, key) == 0) {
            try {
                jdbc.update(INSERT, user, key, selection.originalFileId, nullable(selection.originalRevisionId),
                    selection.revisedFileId, nullable(selection.revisedRevisionId), time);
            } catch (DuplicateKeyException concurrent) {
                jdbc.update(UPDATE, time, time, user, key);
            }
        }
        List<Row> rows;
        try {
            rows = find(user, FIND_UNPINNED, MAX_RECENT, false);
        } catch (BadSqlGrammarException unavailable) {
            requireMissingPinColumn(unavailable);
            trim(user, find(user, LEGACY_FIND, MAX_RECENT, false), TRIM);
            return;
        }
        trim(user, rows, TRIM_UNPINNED);
    }

    /** 取消置顶后重新应用普通记录的保留规则。@author WangYunL */
    void trimUnpinned(String user) {
        trim(user, find(user, FIND_UNPINNED, MAX_RECENT, false), TRIM_UNPINNED);
    }

    private void trim(String user, List<Row> rows, String sql) {
        if (rows.size() == MAX_RECENT) {
            Row oldest = rows.get(MAX_RECENT - 1);
            jdbc.update(sql, user, oldest.openedAt, oldest.openedAt, oldest.key);
        }
    }

    /** 只有数据库明确报告缺列时才回退，避免其他 SQL 错误触发普通清理。@author WangYunL */
    static void requireMissingPinColumn(BadSqlGrammarException failure) {
        SQLException cause = failure.getSQLException();
        if (!MISSING_COLUMN.equals(cause.getSQLState()) && cause.getErrorCode() != ORACLE_INVALID_IDENTIFIER) {
            throw failure;
        }
    }

    private static String nullable(String revisionId) {
        return revisionId.isEmpty() ? null : revisionId;
    }

    void remove(String user, String key) {
        jdbc.update(REMOVE, user, key);
    }

    List<String> positionKeys(String user) {
        return jdbc.queryForList(POSITION_KEYS, String.class, user);
    }

    Position position(String user, String key) {
        return jdbc.query(POSITION, rows -> rows.next() ? new Position(rows.getString(1), rows.getString(2)) : null, user, key);
    }

    /** 续看位置独立于打开时间，同时兼容数据库将相同值更新计为零行的行为。@author WangYunL */
    boolean savePosition(String user, String key, String changeId, String fingerprint) {
        return jdbc.update(SAVE_POSITION, changeId, fingerprint, user, key) > 0 || position(user, key) != null;
    }

    /** 两份快照及差异项的指纹仅用于在服务端验证续看位置。@author WangYunL */
    static final class Position {
        final String changeId;
        final String fingerprint;

        private Position(String changeId, String fingerprint) {
            this.changeId = changeId;
            this.fingerprint = fingerprint;
        }
    }

    /** 数据行只保留标识和时间，展示名称从当前有权限的文档中读取。@author WangYunL */
    static final class Row {
        final String key;
        final ComparisonSelection selection;
        final long openedAt;
        final Boolean pinned;

        private Row(String key, ComparisonSelection selection, long openedAt, Boolean pinned) {
            this.key = key;
            this.selection = selection;
            this.openedAt = openedAt;
            this.pinned = pinned;
        }
    }
}
