package com.onlyoffice.workbook.filter;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.io.StringReader;
import java.util.List;

/** 账号与预设键共同约束读写，更新和移除同时核对保存版本。@author WangYunL */
@Repository
class WorkbookFilterPresetStore {
    private static final String COLUMNS = "preset_key, preset_name, settings_json, saved_at";
    private static final String OWNER = " FROM oo_workbook_filter_preset WHERE user_key = ?";
    private static final String LIST = "SELECT " + COLUMNS + OWNER + " ORDER BY saved_at DESC, preset_key";
    private static final String INSERT = "INSERT INTO oo_workbook_filter_preset (" + COLUMNS + ", user_key) VALUES (?, ?, ?, ?, ?)";
    private static final String UPDATE = "UPDATE oo_workbook_filter_preset"
        + " SET preset_key = ?, preset_name = ?, settings_json = ?, saved_at = ? WHERE user_key = ? AND preset_key = ? AND saved_at = ?";
    private static final String REMOVE = "DELETE" + OWNER + " AND preset_key = ? AND saved_at = ?";
    private static final RowMapper<Row> MAP = (result, index) ->
        new Row(result.getString(1), result.getString(2), result.getString(3), result.getLong(4));
    private final JdbcTemplate jdbc;

    WorkbookFilterPresetStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    List<Row> list(String owner) {
        return jdbc.query(LIST, MAP, owner);
    }

    boolean save(String owner, Row row, String previousKey, long previousVersion) {
        return jdbc.update(previousKey == null ? INSERT : UPDATE, statement -> {
            statement.setString(1, row.key);
            statement.setString(2, row.name);
            statement.setCharacterStream(3, new StringReader(row.settings), row.settings.length());
            statement.setLong(4, row.savedAt);
            statement.setString(5, owner);
            if (previousKey != null) {
                statement.setString(6, previousKey);
                statement.setLong(7, previousVersion);
            }
        }) == 1;
    }

    boolean remove(String owner, String key, long version) {
        return jdbc.update(REMOVE, owner, key, version) == 1;
    }

    /** 数据库层仅保存版本化 JSON 和归属所需的字段。@author WangYunL */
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
