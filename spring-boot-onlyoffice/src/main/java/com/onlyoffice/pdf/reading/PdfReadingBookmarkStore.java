package com.onlyoffice.pdf.reading;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;

/** 按账号、文档和保存版本隔离个人页书签，兼容三种数据库。@author WangYunL */
@Repository
class PdfReadingBookmarkStore {
    private static final String SCOPE = " WHERE user_key = ? AND document_id = ? AND document_revision = ?";
    private static final String PAGE = " AND page_number = ?";
    private static final String UPDATE = "UPDATE oo_pdf_reading_bookmark SET label = ?" + SCOPE + PAGE;
    private final JdbcTemplate jdbc;

    PdfReadingBookmarkStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    List<Bookmark> list(String owner, String document, String revision) {
        return jdbc.query("SELECT page_number, label FROM oo_pdf_reading_bookmark" + SCOPE + " ORDER BY page_number",
            (row, index) -> new Bookmark(row.getInt(1), row.getString(2)), owner, document, revision);
    }

    /** 同一页仅保存一条，首次并发写入时由主键合并。@author WangYunL */
    void save(String owner, String document, String revision, Bookmark bookmark) {
        if (jdbc.update(UPDATE, bookmark.label, owner, document, revision, bookmark.page) != 0) {
            return;
        }
        try {
            jdbc.update("INSERT INTO oo_pdf_reading_bookmark (user_key, document_id, document_revision, page_number, label)"
                + " VALUES (?, ?, ?, ?, ?)", owner, document, revision, bookmark.page, bookmark.label);
        } catch (DuplicateKeyException collision) {
            jdbc.update(UPDATE, bookmark.label, owner, document, revision, bookmark.page);
        }
    }

    void remove(String owner, String document, String revision, int page) {
        jdbc.update("DELETE FROM oo_pdf_reading_bookmark" + SCOPE + PAGE, owner, document, revision, page);
    }

    /** 页面只返回物理页号及用户保存的标题。@author WangYunL */
    static final class Bookmark {
        public final int page;
        public final String label;

        Bookmark(int page, String label) {
            this.page = page;
            this.label = label;
        }
    }
}
