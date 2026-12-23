package com.onlyoffice.document.folder;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/** 使用同一根记录序列化目录和归档写入，适用于三种受支持数据库。@author WangYunL */
@Repository
public class LibraryFolderStore {
    public static final String ROOT = "root";
    private static final String LOCK_ROOT = "SELECT folder_id FROM oo_lib_folder WHERE folder_id = ? FOR UPDATE";
    private static final int MAP_CAPACITY = 32;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;

    LibraryFolderStore(JdbcTemplate jdbc, PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        transaction = new TransactionTemplate(manager);
    }

    public <T> T locked(Supplier<T> action) {
        return transaction.execute(status -> {
            if (jdbc.queryForList(LOCK_ROOT, String.class, ROOT).isEmpty()) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "共享文件夹根记录缺失，请执行工作台建表脚本");
            }
            return action.get();
        });
    }

    public List<Folder> folders() {
        return jdbc.query("SELECT folder_id, parent_id, folder_name, updated_at FROM oo_lib_folder WHERE folder_id <> ?"
            + " ORDER BY folder_name, folder_id", (row, index) -> new Folder(row.getString(1), row.getString(2), row.getString(3), row.getLong(4)), ROOT);
    }

    public Map<String, String> locations() {
        return jdbc.query("SELECT document_id, folder_id FROM oo_lib_file_loc", rows -> {
            Map<String, String> result = new LinkedHashMap<>(MAP_CAPACITY);
            while (rows.next()) {
                result.put(rows.getString(1), rows.getString(2));
            }
            return result;
        });
    }

    void create(String id, String parent, String name, String match) {
        jdbc.update("INSERT INTO oo_lib_folder (folder_id, parent_id, folder_name, name_key, updated_at) VALUES (?, ?, ?, ?, ?)",
            id, parent, name, match, Instant.now().toEpochMilli());
    }

    void rename(String id, String name, String match) {
        jdbc.update("UPDATE oo_lib_folder SET folder_name = ?, name_key = ?, updated_at = ? WHERE folder_id = ?",
            name, match, Instant.now().toEpochMilli(), id);
    }

    void move(String id, String parent) {
        jdbc.update("UPDATE oo_lib_folder SET parent_id = ?, updated_at = ? WHERE folder_id = ?", parent, Instant.now().toEpochMilli(), id);
    }

    void remove(String id) {
        jdbc.update("DELETE FROM oo_lib_folder WHERE folder_id = ?", id);
    }

    /** 仅在工作区确认原件未发布时撤销本次位置预留。@author WangYunL */
    void releaseReservation(String document, String folder) {
        jdbc.update("DELETE FROM oo_lib_file_loc WHERE document_id = ? AND folder_id = ?", document, folder);
    }

    /** 调用方已确认没有实际文件后，清理进程中断遗留的位置再移除空目录。@author WangYunL */
    void removeUnusedLocations(String folder) {
        jdbc.update("DELETE FROM oo_lib_file_loc WHERE folder_id = ?", folder);
    }

    /** 根目录表示无关联，所有变动在同一事务中发布。@author WangYunL */
    void place(String document, String current, String target) {
        if (ROOT.equals(target)) {
            jdbc.update("DELETE FROM oo_lib_file_loc WHERE document_id = ?", document);
        } else if (ROOT.equals(current)) {
            jdbc.update("INSERT INTO oo_lib_file_loc (document_id, folder_id) VALUES (?, ?)", document, target);
        } else {
            jdbc.update("UPDATE oo_lib_file_loc SET folder_id = ? WHERE document_id = ?", target, document);
        }
    }

    /** 普通文件的目录结构供所有具备文档库访问资格的账号浏览。@author WangYunL */
    public static final class Folder {
        public final String id;
        public final String parentId;
        public final String name;
        public final Instant updatedAt;

        Folder(String id, String parentId, String name, long updatedAt) {
            this.id = id;
            this.parentId = parentId;
            this.name = name;
            this.updatedAt = Instant.ofEpochMilli(updatedAt);
        }
    }
}
