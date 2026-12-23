package com.onlyoffice.editor;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.onlyoffice.config.OnlyOfficeProperties;
import com.onlyoffice.document.storage.DocumentDigest;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.security.OnlyOfficeTokens;

import org.springframework.stereotype.Repository;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** 持久化文档版本和终态回调，应用重启后仍可查验保存结果。@author WangYunL */
@Repository
public class DocumentVersionStore {
    private static final int HEX_SHIFT = 4;
    private static final String SESSION_KEY_PATTERN = "[0-9a-f]{32}";
    private static final char[] HEX_DIGITS = "0123456789abcdef".toCharArray();
    private final Path directory;
    private final ObjectMapper json;

    DocumentVersionStore(OnlyOfficeProperties properties, ObjectMapper json) throws IOException {
        this.directory = Files.createDirectories(properties.getStorageDirectory().toAbsolutePath().resolve("versions"));
        this.json = json;
    }

    synchronized void record(EditorSessions.Session session, String status, LocalDocumentStore.Document result)
        throws IOException {
        ObjectNode existing = find(session.key);
        if (existing != null) {
            session.revisionNo = existing.path("revisionNo").asLong();
            session.updatedAt = Instant.parse(existing.path("updateTime").asText());
            return;
        }
        String familyId = session.document.familyId();
        long nextRevision = history(familyId).stream().mapToLong(item -> item.path("revisionNo").asLong()).max().orElse(0L) + 1L;
        Instant savedAt = Instant.now();
        String resultId = result == null ? session.newFileId : result.getId();
        ObjectNode record = json.createObjectNode()
            .put("key", session.key).put("familyId", familyId).put("status", status).put("saveMode", session.saveMode)
            .put("sourceFileId", session.document.getId()).put("newFileId", resultId).put("newUrl", downloadUrl(resultId))
            .put("revisionNo", nextRevision).put("operatorName", session.userName).put("updateTime", savedAt.toString())
            .put("errorMessage", session.errorMessage).put("ticketHash", ticketHash(session.ticket));
        if (result != null) {
            record.put("fileSize", result.getSize()).put("contentHash", DocumentDigest.sha256(result.content()));
        }

        Path temp = Files.createTempFile(directory, ".version-", ".tmp");
        try {
            json.writeValue(temp.toFile(), record);
            Files.move(temp, directory.resolve(session.key + ".json"), StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temp);
        }
        session.revisionNo = nextRevision;
        session.updatedAt = savedAt;
    }

    public List<ObjectNode> history(String familyId) throws IOException {
        List<ObjectNode> entries = new ArrayList<>();
        try (DirectoryStream<Path> paths = Files.newDirectoryStream(directory, "*.json")) {
            for (Path path : paths) {
                ObjectNode record = read(path);
                if (familyId.equals(record.path("familyId").asText())) {
                    entries.add(publicData(record));
                }
            }
        }
        entries.sort(Comparator.comparingLong((JsonNode item) -> item.path("revisionNo").asLong()).reversed());
        return entries;
    }

    ObjectNode status(String key) throws IOException {
        ObjectNode record = find(key);
        return record == null ? null : publicData(record);
    }

    boolean completedCallback(String key, String ticket) throws IOException {
        ObjectNode record = find(key);
        return record != null && ticket != null && OnlyOfficeTokens.same(record.path("ticketHash").asText(), ticketHash(ticket));
    }

    static String downloadUrl(String id) {
        return id == null ? null : "/api/documents/" + id + "/download";
    }

    private ObjectNode find(String key) throws IOException {
        if (key == null || !key.matches(SESSION_KEY_PATTERN)) {
            return null;
        }
        Path path = directory.resolve(key + ".json");
        return Files.isRegularFile(path) ? read(path) : null;
    }

    private ObjectNode read(Path path) throws IOException {
        try (InputStream input = Files.newInputStream(path)) {
            JsonNode entry = json.readTree(input);
            if (!(entry instanceof ObjectNode)) {
                throw new IOException("文档版本记录无效");
            }
            return (ObjectNode) entry;
        }
    }

    private ObjectNode publicData(ObjectNode record) {
        record.remove("ticketHash");
        record.remove("familyId");
        return record;
    }

    private String ticketHash(String ticket) {
        return hex(digest().digest(ticket.getBytes(StandardCharsets.UTF_8)));
    }

    private MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("无法初始化版本摘要", e);
        }
    }

    private String hex(byte[] bytes) {
        StringBuilder result = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) {
            result.append(HEX_DIGITS[(value & 0xF0) >>> HEX_SHIFT]).append(HEX_DIGITS[value & 0x0F]);
        }
        return result.toString();
    }
}
