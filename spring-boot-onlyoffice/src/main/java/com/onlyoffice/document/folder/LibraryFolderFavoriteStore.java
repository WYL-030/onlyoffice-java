package com.onlyoffice.document.folder;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;

/** 以工作台账号和目录标识保存个人收藏，三库共用普通 SQL。@author WangYunL */
@Repository
class LibraryFolderFavoriteStore {
    private static final String SELECT = "SELECT folder_id FROM oo_lib_folder_fav WHERE user_key = ? ORDER BY favored_at DESC, folder_id";
    private static final String EXISTS = "SELECT COUNT(*) FROM oo_lib_folder_fav WHERE user_key = ? AND folder_id = ?";
    private static final String INSERT = "INSERT INTO oo_lib_folder_fav (user_key, folder_id, favored_at) VALUES (?, ?, ?)";
    private static final String DELETE = "DELETE FROM oo_lib_folder_fav WHERE user_key = ? AND folder_id = ?";
    private final JdbcTemplate jdbc;

    LibraryFolderFavoriteStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    List<String> list(String user) {
        return jdbc.queryForList(SELECT, String.class, user);
    }

    /** 调用方在共享目录事务锁下写入，重复收藏保留原排序时间。@author WangYunL */
    void favorite(String user, String id) {
        Integer count = jdbc.queryForObject(EXISTS, Integer.class, user, id);
        if (Integer.valueOf(0).equals(count)) {
            jdbc.update(INSERT, user, id, Instant.now().toEpochMilli());
        }
    }

    void remove(String user, String id) {
        jdbc.update(DELETE, user, id);
    }
}
