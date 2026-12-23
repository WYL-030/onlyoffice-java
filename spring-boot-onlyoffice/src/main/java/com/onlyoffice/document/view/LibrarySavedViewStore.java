package com.onlyoffice.document.view;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;

/** 仅以当前账号键读写视图，查询返回的各列均为用户自己的记录。@author WangYunL */
@Repository
class LibrarySavedViewStore {
    private static final String SELECT = "SELECT view_id, view_name, settings_json FROM oo_library_saved_view WHERE user_key = ? ORDER BY view_name, view_id";
    private static final String INSERT = "INSERT INTO oo_library_saved_view (user_key, view_id, view_name, name_key, settings_json) VALUES (?, ?, ?, ?, ?)";
    private static final String DELETE = "DELETE FROM oo_library_saved_view WHERE user_key = ? AND view_id = ?";
    private static final String COUNT = "SELECT COUNT(*) FROM oo_library_saved_view WHERE user_key = ?";
    private final JdbcTemplate jdbc;

    LibrarySavedViewStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    List<Row> list(String user) {
        return jdbc.query(SELECT, (row, index) -> new Row(row.getString(1), row.getString(2), row.getString(3)), user);
    }

    int count(String user) {
        return jdbc.queryForObject(COUNT, Integer.class, user);
    }

    void insert(String user, Row view, String nameKey) {
        jdbc.update(INSERT, user, view.id, view.name, nameKey, view.settings);
    }

    void remove(String user, String id) {
        jdbc.update(DELETE, user, id);
    }

    /** 持久化行保留 JSON 原值，业务层在返回前验证并转换。@author WangYunL */
    static final class Row {
        final String id;
        final String name;
        final String settings;

        Row(String id, String name, String settings) {
            this.id = id;
            this.name = name;
            this.settings = settings;
        }
    }
}
