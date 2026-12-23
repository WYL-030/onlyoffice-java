package com.onlyoffice.editor.comparison;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** 个人备注与核对选中状态独立写入，以版本值防止误覆盖其他窗口的编辑。@author WangYunL */
@Repository
public class ComparisonReviewNoteStore {
    private static final String PAIR = " WHERE user_key = ? AND pair_key = ?";
    private static final String CHANGE = PAIR + " AND change_id = ?";
    private static final String VERSION = CHANGE + " AND note_version = ?";
    private static final String LIST = "SELECT change_id, note_body, note_version FROM oo_comparison_review_note" + PAIR;
    private static final String FIND = "SELECT note_version FROM oo_comparison_review_note" + CHANGE;
    private static final String INSERT = "INSERT INTO oo_comparison_review_note"
        + " (user_key, pair_key, change_id, note_body, note_version) VALUES (?, ?, ?, ?, ?)";
    private static final String UPDATE = "UPDATE oo_comparison_review_note SET note_body = ?, note_version = ?" + VERSION;
    private static final String REMOVE = "DELETE FROM oo_comparison_review_note" + VERSION;
    private final JdbcTemplate jdbc;

    ComparisonReviewNoteStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Map<String, Note> list(String user, String pair) {
        return jdbc.query(LIST, rows -> {
            Map<String, Note> notes = new LinkedHashMap<>();
            while (rows.next()) {
                notes.put(rows.getString(1), new Note(rows.getString(2), rows.getString(3)));
            }
            return notes;
        }, user, pair);
    }

    boolean save(String user, String pair, String change, String expected, Note note) {
        if (note.text.isEmpty()) {
            boolean removed = !expected.isEmpty() && jdbc.update(REMOVE, user, pair, change, expected) > 0;
            return removed || jdbc.queryForList(FIND, String.class, user, pair, change).isEmpty();
        }
        if (!expected.isEmpty()) {
            return jdbc.update(UPDATE, note.text, note.version, user, pair, change, expected) > 0;
        }
        try {
            jdbc.update(INSERT, user, pair, change, note.text, note.version);
            return true;
        } catch (DuplicateKeyException concurrent) {
            return false;
        }
    }

    /** 版本令牌只用于同一条个人备注的并发校验。@author WangYunL */
    public static final class Note {
        final String text;
        final String version;

        Note(String text, String version) {
            this.text = text;
            this.version = version;
        }

        public Map<String, String> view() {
            if (text.isEmpty()) {
                return Collections.emptyMap();
            }
            Map<String, String> value = new LinkedHashMap<>(4);
            value.put("text", text);
            value.put("version", version);
            return value;
        }
    }
}
