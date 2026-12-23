package com.onlyoffice.document.storage;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.util.UUID;

/** 编辑锁随文件元数据保存，轮次标识保护锁定和解除操作免受过期请求影响。@author WangYunL */
final class DocumentEditLock {
    static final DocumentEditLock DEFAULT = new DocumentEditLock(false, "");
    private static final String FIELD = "editLock";
    final boolean locked;
    final String revision;

    private DocumentEditLock(boolean locked, String revision) {
        this.locked = locked;
        this.revision = revision;
    }

    static DocumentEditLock changeTo(boolean locked) {
        return new DocumentEditLock(locked, UUID.randomUUID().toString());
    }

    static DocumentEditLock read(JsonNode metadata) throws IOException {
        JsonNode saved = metadata.path(FIELD);
        if (saved.isMissingNode()) {
            return DEFAULT;
        }
        JsonNode locked = saved.path("locked");
        String revision = saved.path("revision").asText("");
        if (!locked.isBoolean() || !LocalDocumentStore.validId(revision)) {
            throw new IOException("文件编辑锁信息无效");
        }
        return new DocumentEditLock(locked.asBoolean(), revision);
    }

    void write(ObjectNode metadata) {
        metadata.putObject(FIELD).put("locked", locked).put("revision", revision);
    }
}
