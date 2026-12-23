package com.onlyoffice.editor.comparison.pdf;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** 每位用户在同一对 PDF 快照中的阅读位置独立保存。@author WangYunL */
@Repository
class PdfComparisonPositionStore {
    private static final String SCOPE = " WHERE user_key = ? AND pair_key = ?";
    private static final String FIND = "SELECT page_pair FROM oo_pdf_comparison_position" + SCOPE;
    private static final String UPDATE = "UPDATE oo_pdf_comparison_position SET page_pair = ?" + SCOPE;
    private static final String INSERT = "INSERT INTO oo_pdf_comparison_position (user_key, pair_key, page_pair) VALUES (?, ?, ?)";
    private final JdbcTemplate jdbc;

    PdfComparisonPositionStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    String find(String user, String scope) {
        return jdbc.query(FIND, rows -> rows.next() ? rows.getString(1) : "", user, scope);
    }

    /** 并发建立记录或数据库将相同值计为零行时，仍保留同一条位置。@author WangYunL */
    void save(String user, String scope, String pair) {
        if (jdbc.update(UPDATE, pair, user, scope) > 0) {
            return;
        }
        try {
            jdbc.update(INSERT, user, scope, pair);
        } catch (DuplicateKeyException concurrent) {
            jdbc.update(UPDATE, pair, user, scope);
        }
    }
}
