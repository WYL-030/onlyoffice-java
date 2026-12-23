package com.onlyoffice.document.template;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;

/** 模板列表只读取元数据，二进制内容在 JDBC 连接内流式读写。@author WangYunL */
@Repository
class DocumentTemplateStore {
    private static final String COLUMNS = "template_id, template_name, file_type, byte_size, created_at";
    private static final String TABLE = " FROM oo_document_template";
    private static final String OWNER_AND_ID = " WHERE user_key = ? AND template_id = ?";
    private final JdbcTemplate jdbc;

    DocumentTemplateStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    List<Entry> list(String owner) {
        return jdbc.query("SELECT " + COLUMNS + TABLE + " WHERE user_key = ? ORDER BY created_at DESC, template_id",
            (result, index) -> entry(result), owner);
    }

    void insert(String owner, Entry entry, InputStream input) {
        jdbc.update(connection -> {
            PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO oo_document_template (user_key, " + COLUMNS + ", template_content) VALUES (?, ?, ?, ?, ?, ?, ?)");
            statement.setString(1, owner);
            statement.setString(2, entry.id);
            statement.setString(3, entry.name);
            statement.setString(4, entry.fileType);
            statement.setLong(5, entry.size);
            statement.setLong(6, entry.createdAt.toEpochMilli());
            statement.setBinaryStream(7, input, entry.size);
            return statement;
        });
    }

    <T> T read(String owner, String id, ContentReader<T> reader) throws IOException {
        try {
            return jdbc.query("SELECT " + COLUMNS + ", template_content" + TABLE + OWNER_AND_ID, result -> {
                if (!result.next()) {
                    return null;
                }
                try (InputStream input = result.getBinaryStream("template_content")) {
                    return reader.read(entry(result), input);
                } catch (IOException failure) {
                    throw new UncheckedIOException(failure);
                }
            }, owner, id);
        } catch (UncheckedIOException failure) {
            throw failure.getCause();
        }
    }

    boolean remove(String owner, String id) {
        return jdbc.update("DELETE" + TABLE + OWNER_AND_ID, owner, id) != 0;
    }

    private Entry entry(ResultSet result) throws SQLException {
        return new Entry(result.getString("template_id"), result.getString("template_name"),
            result.getString("file_type"), result.getLong("byte_size"), Instant.ofEpochMilli(result.getLong("created_at")));
    }

    /** 目录项不携带账号键或文件字节。@author WangYunL */
    static final class Entry {
        private final String id;
        private final String name;
        private final String fileType;
        private final long size;
        private final Instant createdAt;

        Entry(String id, String name, String fileType, long size, Instant createdAt) {
            this.id = id;
            this.name = name;
            this.fileType = fileType;
            this.size = size;
            this.createdAt = createdAt;
        }

        public String getId() { return id; }
        public String getName() { return name; }
        public String getFileType() { return fileType; }
        public long getSize() { return size; }
        public Instant getCreatedAt() { return createdAt; }
    }

    /** 让调用方在结果集有效时读取完整内容。@author WangYunL */
    interface ContentReader<T> {
        /**
         * 在流关闭前完成预览或文档发布。
         *
         * @param entry 模板元数据
         * @param input 当前数据库内容流
         * @return 读取或发布的结果
         * @throws IOException 文件流读取或发布失败
         * @author WangYunL
         */
        T read(Entry entry, InputStream input) throws IOException;
    }
}
