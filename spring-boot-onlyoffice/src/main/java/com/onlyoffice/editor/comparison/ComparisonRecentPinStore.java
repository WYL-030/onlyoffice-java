package com.onlyoffice.editor.comparison;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashMap;
import java.util.Map;

/** 置顶写入在事务中锁定账号的已有记录，使并发请求共用同一个置顶上限。@author WangYunL */
@Repository
class ComparisonRecentPinStore {
    private static final String LOCK_ROWS = "SELECT pair_key, pinned_at FROM oo_comparison_recent"
        + " WHERE user_key = ? ORDER BY pair_key FOR UPDATE";
    private static final String UPDATE = "UPDATE oo_comparison_recent SET pinned_at = ? WHERE user_key = ? AND pair_key = ?";
    private static final String FIND = "SELECT pinned_at FROM oo_comparison_recent WHERE user_key = ? AND pair_key = ?";
    private final JdbcTemplate jdbc;
    private final ComparisonRecentStore recent;

    ComparisonRecentPinStore(JdbcTemplate jdbc, ComparisonRecentStore recent) {
        this.jdbc = jdbc;
        this.recent = recent;
    }

    /** 针对本次比较读取账号自己的单条置顶状态。@author WangYunL */
    Boolean pinned(String user, String key) {
        return jdbc.query(FIND, rows -> rows.next() ? Boolean.valueOf(rows.getObject(1) != null) : null, user, key);
    }

    @Transactional(rollbackFor = Exception.class)
    public void change(String user, String key, boolean pinned, long time) {
        Map<String, Boolean> records = jdbc.query(LOCK_ROWS, rows -> {
            Map<String, Boolean> state = new HashMap<>(16);
            while (rows.next()) {
                state.put(rows.getString(1), rows.getObject(2) != null);
            }
            return state;
        }, user);
        Boolean previous = records.get(key);
        if (previous == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到该最近比较记录");
        }
        if (previous == pinned) {
            return;
        }
        if (pinned && records.values().stream().filter(Boolean.TRUE::equals).count() >= ComparisonRecentStore.MAX_PINNED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "最多置顶 12 组比较，请先取消一组置顶");
        }
        jdbc.update(UPDATE, pinned ? time : null, user, key);
        if (!pinned) {
            recent.trimUnpinned(user);
        }
    }
}
