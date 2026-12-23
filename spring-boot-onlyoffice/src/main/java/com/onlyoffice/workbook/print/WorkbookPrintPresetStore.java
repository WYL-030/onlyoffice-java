package com.onlyoffice.workbook.print;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.util.List;

/** 从工作台数据库读取账号自己的打印预设。@author WangYunL */
@Repository
class WorkbookPrintPresetStore {
    private static final String COLUMNS = "preset_key, preset_name, settings_json, saved_at";
    private static final String TABLE_SCOPE = " FROM oo_workbook_print_preset WHERE user_key = ? AND document_id = ?";
    private static final String SELECT = "SELECT " + COLUMNS + TABLE_SCOPE + " ORDER BY saved_at DESC, preset_key";
    private static final String FIND = "SELECT " + COLUMNS + TABLE_SCOPE + " AND preset_key = ?";
    private static final String REMOVE = "DELETE" + TABLE_SCOPE + " AND preset_key = ?";
    private static final String REMOVE_VERSION = REMOVE + " AND saved_at = ?";
    private static final String INSERT = "INSERT INTO oo_workbook_print_preset (user_key, document_id, " + COLUMNS + ") VALUES (?, ?, ?, ?, ?, ?)";
    private static final String UPDATE = "UPDATE oo_workbook_print_preset SET preset_key = ?, preset_name = ?, settings_json = ?, saved_at = ?"
        + " WHERE user_key = ? AND document_id = ? AND preset_key = ? AND saved_at = ?";
    private static final RowMapper<Row> MAP = (result, index) ->
        new Row(result.getString(1), result.getString(2), result.getString(3), result.getLong(4));
    private final JdbcTemplate jdbc;

    WorkbookPrintPresetStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    List<Row> list(String user, String document) {
        return jdbc.query(SELECT, MAP, user, document);
    }

    Row find(String user, String document, String key) {
        List<Row> rows = jdbc.query(FIND, MAP, user, document, key);
        return rows.isEmpty() ? null : rows.get(0);
    }

    void insert(String user, String document, Row row) {
        jdbc.update(INSERT, user, document, row.key, row.name, row.settings, row.savedAt);
    }

    void remove(String user, String document, String key) {
        jdbc.update(REMOVE, user, document, key);
    }

    /** 用上次读取的保存时间匹配原记录，避免覆盖较新设置。@author WangYunL */
    boolean update(String user, String document, Row previous, Row next) {
        return jdbc.update(UPDATE, next.key, next.name, next.settings, next.savedAt,
            user, document, previous.key, previous.savedAt) == 1;
    }

    boolean removeVersion(String user, String document, String key, long savedAt) {
        return jdbc.update(REMOVE_VERSION, user, document, key, savedAt) == 1;
    }

    /** 预设存储的内容与所属账号、工作簿组合后使用。@author WangYunL */
    static final class Row {
        final String key;
        final String name;
        final String settings;
        final long savedAt;

        Row(String key, String name, String settings, long savedAt) {
            this.key = key;
            this.name = name;
            this.settings = settings;
            this.savedAt = savedAt;
        }
    }
}
