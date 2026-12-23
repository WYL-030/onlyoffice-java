package com.onlyoffice.document.tag;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 标签及关联记录统一带账号键，同一标签的写操作在事务内串行。@author WangYunL */
@Repository
class DocumentTagStore {
    private static final String OWNER_TAG = " WHERE user_key = ? AND tag_id = ?";
    private static final String FIND = "SELECT tag_id FROM oo_document_tag" + OWNER_TAG;
    private static final String LOCK_TAG = FIND + " FOR UPDATE";
    private static final String LIST = "SELECT t.tag_id, t.tag_name, t.tag_color, l.document_id FROM oo_document_tag t"
        + " LEFT JOIN oo_doc_tag_link l ON l.user_key = t.user_key AND l.tag_id = t.tag_id"
        + " WHERE t.user_key = ? ORDER BY t.tag_name, t.tag_id, l.document_id";
    private static final String INSERT_TAG = "INSERT INTO oo_document_tag"
        + " (user_key, tag_id, tag_name, name_key, tag_color) VALUES (?, ?, ?, ?, ?)";
    private static final String RENAME_TAG = "UPDATE oo_document_tag SET tag_name = ?, name_key = ?, tag_color = ?" + OWNER_TAG;
    private static final String REMOVE_TAG = "DELETE FROM oo_document_tag" + OWNER_TAG;
    private static final String SELECT_LINKS = "SELECT document_id FROM oo_doc_tag_link" + OWNER_TAG + " AND document_id IN (";
    private static final String INSERT_LINK = "INSERT INTO oo_doc_tag_link (user_key, tag_id, document_id) VALUES (?, ?, ?)";
    private static final String REMOVE_LINK = "DELETE FROM oo_doc_tag_link" + OWNER_TAG + " AND document_id IN (";
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;

    DocumentTagStore(JdbcTemplate jdbc, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    List<Tag> list(String owner) {
        return jdbc.query(LIST, result -> {
            List<Tag> tags = new ArrayList<>();
            Tag current = null;
            while (result.next()) {
                String id = result.getString(1);
                if (current == null || !current.id.equals(id)) {
                    current = new Tag(id, result.getString(2), result.getString(3));
                    tags.add(current);
                }
                String document = result.getString(4);
                if (document != null) {
                    current.fileIds.add(document);
                }
            }
            return tags;
        }, owner);
    }

    void insert(String owner, Tag tag, String nameKey) {
        jdbc.update(INSERT_TAG, owner, tag.id, tag.name, nameKey, tag.color);
    }

    boolean rename(String owner, Tag tag, String nameKey) {
        int count = jdbc.update(RENAME_TAG, tag.name, nameKey, tag.color, owner, tag.id);
        return count != 0 || !jdbc.queryForList(FIND, String.class, owner, tag.id).isEmpty();
    }

    boolean remove(String owner, String id) {
        return jdbc.update(REMOVE_TAG, owner, id) != 0;
    }

    /** 请求只改变一个标签与这组文件的关系，重复添加或移除可安全执行。@author WangYunL */
    boolean changeLinks(String owner, String id, List<String> files, boolean assigned) {
        return Boolean.TRUE.equals(transaction.execute(status -> {
            if (jdbc.queryForList(LOCK_TAG, String.class, owner, id).isEmpty()) {
                return false;
            }
            List<Object> args = new ArrayList<>(files.size() + 2);
            args.add(owner);
            args.add(id);
            args.addAll(files);
            String clause = String.join(",", Collections.nCopies(files.size(), "?")) + ")";
            if (assigned) {
                Set<String> existing = new HashSet<>(jdbc.queryForList(SELECT_LINKS + clause, String.class, args.toArray()));
                for (String file : files) {
                    if (!existing.contains(file)) {
                        jdbc.update(INSERT_LINK, owner, id, file);
                    }
                }
            } else {
                jdbc.update(REMOVE_LINK + clause, args.toArray());
            }
            return true;
        }));
    }

    /** 标签列表同时返回当前账号对应的文件标识。@author WangYunL */
    public static final class Tag {
        public final String id;
        public final String name;
        public final String color;
        public final List<String> fileIds = new ArrayList<>();

        Tag(String id, String name, String color) {
            this.id = id;
            this.name = name;
            this.color = color;
        }
    }
}
