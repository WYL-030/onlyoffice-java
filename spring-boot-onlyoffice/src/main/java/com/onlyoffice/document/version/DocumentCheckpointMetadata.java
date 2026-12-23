package com.onlyoffice.document.version;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.onlyoffice.config.OnlyOfficeProperties;
import com.onlyoffice.document.storage.LocalDocumentStore;

import org.springframework.stereotype.Repository;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.UUID;

/** 版本标记随内容摘要存为独立元数据，使用同目录原子替换。@author WangYunL */
@Repository
class DocumentCheckpointMetadata {
    private final Path root;
    private final ObjectMapper json;

    DocumentCheckpointMetadata(OnlyOfficeProperties properties, ObjectMapper json) {
        this.root = properties.getStorageDirectory().toAbsolutePath().normalize().resolve("revision-labels");
        this.json = json;
    }

    Entry read(String fileId, String digest) throws IOException {
        Path path = path(fileId, digest);
        return Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) ? json.readValue(path.toFile(), Entry.class) : null;
    }

    Entry write(String fileId, String digest, String title, String note, String operator) throws IOException {
        Path path = path(fileId, digest);
        Entry entry = new Entry();
        entry.title = title;
        entry.note = note;
        entry.revision = UUID.randomUUID().toString();
        entry.operator = operator;
        entry.updatedAt = Instant.now().toString();
        Files.createDirectories(path.getParent());
        Path temp = Files.createTempFile(path.getParent(), ".checkpoint-", ".tmp");
        try {
            json.writeValue(temp.toFile(), entry);
            Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
        return entry;
    }

    private Path path(String id, String digest) {
        if (!LocalDocumentStore.validId(id) || !DocumentRevisionArchive.validDigest(digest)) {
            throw new IllegalArgumentException("版本标记路径无效");
        }
        return root.resolve(id).resolve(digest + ".json");
    }

    /** 标记说明维护轮次与源文件的保存版本分别记录。@author WangYunL */
    static final class Entry {
        public String title;
        public String note;
        public String revision;
        public String operator;
        public String updatedAt;

        void addTo(ObjectNode row) {
            row.putObject("checkpoint").put("title", title).put("note", note).put("revision", revision)
                .put("operator", operator).put("updatedAt", updatedAt);
        }
    }
}
