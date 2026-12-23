package com.onlyoffice.document.storage;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.time.Instant;
import java.time.format.DateTimeParseException;

/** 文件回收状态随原元数据保留，历次请求通过本轮标识避免误重放。@author WangYunL */
final class DocumentTrashState {
    static final DocumentTrashState ACTIVE = new DocumentTrashState("", null, null, null);
    final String cycle;
    final Instant movedAt;
    final String movedBy;
    final Instant restoredAt;

    private DocumentTrashState(String cycle, Instant movedAt, String movedBy, Instant restoredAt) {
        this.cycle = cycle;
        this.movedAt = movedAt;
        this.movedBy = movedBy;
        this.restoredAt = restoredAt;
    }

    static DocumentTrashState moved(String cycle, String movedBy) {
        return new DocumentTrashState(cycle, Instant.now(), movedBy, null);
    }

    DocumentTrashState restored() {
        return new DocumentTrashState(cycle, movedAt, movedBy, Instant.now());
    }

    boolean inTrash() {
        return movedAt != null && restoredAt == null;
    }

    static DocumentTrashState read(JsonNode document) throws IOException {
        JsonNode state = document.path("trash");
        if (state.isMissingNode()) {
            return ACTIVE;
        }
        String cycle = state.path("cycle").asText("");
        String operator = state.path("movedBy").asText("");
        if (!state.isObject() || !LocalDocumentStore.validId(cycle) || operator.isEmpty()) {
            throw new IOException("文件的回收状态无效");
        }
        try {
            Instant moved = Instant.parse(state.path("movedAt").asText());
            Instant restored = state.has("restoredAt") ? Instant.parse(state.path("restoredAt").asText()) : null;
            return new DocumentTrashState(cycle, moved, operator, restored);
        } catch (DateTimeParseException failure) {
            throw new IOException("文件的回收时间无效", failure);
        }
    }

    void write(ObjectNode document) {
        ObjectNode state = document.putObject("trash");
        state.put("cycle", cycle).put("movedBy", movedBy).put("movedAt", movedAt.toString());
        if (restoredAt != null) {
            state.put("restoredAt", restoredAt.toString());
        }
    }
}
