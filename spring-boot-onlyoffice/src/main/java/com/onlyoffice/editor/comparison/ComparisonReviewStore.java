package com.onlyoffice.editor.comparison;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 个人核对状态按认证账号与有序比较指纹存储。@author WangYunL */
@Repository
public class ComparisonReviewStore {
    private static final String SCOPE = " WHERE user_key = ? AND pair_key = ?";
    private static final String FIND = "SELECT change_id FROM oo_comparison_review" + SCOPE;
    private static final String INSERT = "INSERT INTO oo_comparison_review (user_key, pair_key, change_id) VALUES (?, ?, ?)";
    private static final String REMOVE = "DELETE FROM oo_comparison_review" + SCOPE + " AND change_id = ?";
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;

    ComparisonReviewStore(JdbcTemplate jdbc, PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        transactions = new TransactionTemplate(manager);
    }

    public List<String> list(String user, String pair) {
        return jdbc.queryForList(FIND, String.class, user, pair);
    }

    /** 重复添加保留一条，重复取消保持同一状态。@author WangYunL */
    public void set(String user, String pair, String change, boolean reviewed) {
        if (!reviewed) {
            jdbc.update(REMOVE, user, pair, change);
            return;
        }
        try {
            jdbc.update(INSERT, user, pair, change);
        } catch (DuplicateKeyException ignored) {
            // 联合主键已由同一操作或其他浏览器写入。@author WangYunL
        }
    }

    /** 每次跨差异类别的批量修改共用事务，重复核对时只加入原先缺少的记录。@author WangYunL */
    public void setBatch(String user, Map<String, List<String>> groups, boolean reviewed) {
        transactions.executeWithoutResult(status -> {
            List<Object[]> parameters = new ArrayList<>();
            for (Map.Entry<String, List<String>> group : groups.entrySet()) {
                String pair = group.getKey();
                Set<String> existing = reviewed ? new HashSet<>(list(user, pair)) : Collections.emptySet();
                for (String change : group.getValue()) {
                    if (!existing.contains(change)) {
                        parameters.add(new Object[]{user, pair, change});
                    }
                }
            }
            if (!parameters.isEmpty()) {
                jdbc.batchUpdate(reviewed ? INSERT : REMOVE, parameters);
            }
        });
    }
}
