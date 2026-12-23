package com.onlyoffice.editor.history;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.onlyoffice.document.storage.DocumentDigest;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.document.version.DocumentRevisionLibrary;
import com.onlyoffice.editor.EditorConfigBuilder;
import com.onlyoffice.editor.EditorSessions;
import com.onlyoffice.editor.OnlyOfficeEditorService;
import com.onlyoffice.security.OnlyOfficeTokens;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** 将核验过的归档记录映射为 ONLYOFFICE 时间线，并按需签发只读版本。@author WangYunL */
@Service
class EditorVersionHistory {
    private static final Pattern ARCHIVE_DIGEST = Pattern.compile("[0-9a-f]{64}");
    private final EditorSessions sessions;
    private final DocumentRevisionLibrary revisions;
    private final EditorConfigBuilder config;
    private final OnlyOfficeTokens tokens;

    EditorVersionHistory(EditorSessions sessions, DocumentRevisionLibrary revisions,
                         EditorConfigBuilder config, OnlyOfficeTokens tokens) {
        this.sessions = sessions;
        this.revisions = revisions;
        this.config = config;
        this.tokens = tokens;
    }

    List<Map<String, Object>> entries(String key, String username) throws IOException {
        EditorSessions.Session current = viewer(key, username);
        List<ObjectNode> rows = revisions.history(current.document.getId());
        Set<String> seen = new HashSet<>();
        String currentDigest = DocumentDigest.sha256(current.snapshot);
        seen.add(currentDigest);
        Map<String, Object> currentEntry = entry(current.key, current.document.getUpdatedAt().toString(), "当前打开的版本");
        currentEntry.put("versionName", current.document.getName());
        currentEntry.put("fileSize", Files.size(current.snapshot));
        List<Map<String, Object>> entries = new ArrayList<>();
        // 保存记录按新到旧返回。先选出每份内容最新的记录，再由旧到新编排时间线。@author WangYunL
        for (ObjectNode row : rows) {
            JsonNode content = row.path("content");
            String digest = content.path("digest").asText();
            String fileId = content.path("fileId").asText();
            if (!digest.isEmpty() && seen.add(digest)) {
                Map<String, Object> item = entry(historyKey(current, fileId, digest), row.path("updateTime").asText(),
                    row.path("operatorName").asText("历史归档"));
                item.put("fileId", fileId);
                item.put("digest", digest);
                item.put("versionName", row.path("versionName").asText());
                item.put("uploadFileName", row.path("uploadFileName").asText());
                item.put("versionNote", row.path("versionNote").asText());
                // 对照清单使用保存记录的来源和大小，缺少数据的旧记录留空。@author WangYunL
                item.put("saveMode", row.path("saveMode").asText());
                item.put("operatorName", row.path("operatorName").asText());
                if (row.path("fileSize").isIntegralNumber()) {
                    item.put("fileSize", row.path("fileSize").asLong());
                }
                entries.add(item);
            } else if (currentDigest.equals(digest) && current.document.getId().equals(fileId)) {
                currentEntry.putIfAbsent("versionNote", row.path("versionNote").asText(null));
                currentEntry.putIfAbsent("uploadFileName", row.path("uploadFileName").asText(null));
                currentEntry.putIfAbsent("operatorName", row.path("operatorName").asText(null));
            }
        }
        Collections.reverse(entries);
        // 比较入口使用画布快照的摘要，避免打开时间线后保存的内容被误当成当前稿。@author WangYunL
        currentEntry.put("snapshotDigest", currentDigest);
        entries.add(currentEntry);
        for (int index = 0; index < entries.size(); index++) {
            entries.get(index).put("version", index + 1);
        }
        return entries;
    }

    Map<String, Object> data(String key, String username, String fileId, String digest, int version) throws IOException {
        EditorSessions.Session current = viewer(key, username);
        if (version < 1 || fileId.isEmpty() != digest.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "历史版本参数无效");
        }
        boolean currentVersion = fileId.isEmpty() && digest.isEmpty();
        EditorSessions.Session snapshot = current;
        if (!currentVersion) {
            LocalDocumentStore.Document archived = revisions.timelineSource(current.document, fileId, digest);
            snapshot = sessions.open(archived, false, OnlyOfficeEditorService.OVERWRITE, username);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("version", version);
        data.put("key", currentVersion ? current.key : historyKey(current, fileId, digest));
        data.put("fileType", snapshot.document.getFileType());
        data.put("url", config.sourceUrl(snapshot));
        data.put("token", tokens.jwt(data));
        return data;
    }

    /** 两份快照都必须属于当前会话的谱系；当前稿优先取会话中实际打开的字节。@author WangYunL */
    EditorVersionArchive.Pair bundleSources(String key, String username, JsonNode request) throws IOException {
        EditorSessions.Session current = viewer(key, username);
        JsonNode original = request.path("original");
        JsonNode revised = request.path("revised");
        String originalDigest = original.path("digest").asText();
        String revisedDigest = revised.path("digest").asText();
        if (originalDigest.equals(revisedDigest)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择两份不同的版本");
        }
        String currentDigest = DocumentDigest.sha256(current.snapshot);
        return new EditorVersionArchive.Pair(bundleSource(current, currentDigest, original, originalDigest),
            bundleSource(current, currentDigest, revised, revisedDigest));
    }

    private EditorVersionArchive.Source bundleSource(EditorSessions.Session current, String currentDigest, JsonNode source, String digest)
        throws IOException {
        String id = source.path("fileId").asText();
        if (id.isEmpty() || !ARCHIVE_DIGEST.matcher(digest).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "历史版本参数无效");
        }
        if (current.document.getId().equals(id) && currentDigest.equals(digest)) {
            return new EditorVersionArchive.Source(current.snapshot, current.document.getName(), current.document.getFileType(), digest);
        }
        LocalDocumentStore.Document archived = revisions.timelineSource(current.document, id, digest);
        return new EditorVersionArchive.Source(archived.content(), archived.getName(), archived.getFileType(), digest);
    }

    private EditorSessions.Session viewer(String key, String username) throws IOException {
        EditorSessions.Session session = sessions.get(key);
        if (session == null) {
            throw new ResponseStatusException(HttpStatus.GONE, "查看会话已过期，请重新打开文档");
        }
        if (session.edit || !session.userName.equals(username) || session.document.getId() == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "该会话无法查看版本历史");
        }
        if (!revisions.timelineAvailable(session.document)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "该文件无法查看版本历史");
        }
        return session;
    }

    private static String historyKey(EditorSessions.Session current, String fileId, String digest) {
        return DocumentDigest.sha256(current.key + '/' + fileId + '/' + digest);
    }

    private static Map<String, Object> entry(String key, String created, String author) {
        Map<String, Object> result = new LinkedHashMap<>();
        Map<String, String> user = new LinkedHashMap<>();
        user.put("id", DocumentDigest.sha256(author));
        user.put("name", author);
        result.put("key", key);
        result.put("created", created);
        result.put("user", user);
        return result;
    }
}
