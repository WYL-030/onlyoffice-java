package com.onlyoffice.document.storage;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.UUID;

/** 文件说明作为纯文本元数据保存，轮次用于判断并发更新。@author WangYunL */
public final class DocumentDescription {
    private static final String FIELD = "description";
    private static final int MAX_LENGTH = 2000;
    private static final char LINE_FEED = '\n';
    private static final char TAB = '\t';
    private static final DocumentDescription EMPTY = new DocumentDescription("", "", null);
    public final String text;
    public final String revision;
    public final Instant updatedAt;

    private DocumentDescription(String text, String revision, Instant updatedAt) {
        this.text = text;
        this.revision = revision;
        this.updatedAt = updatedAt;
    }

    public static String input(JsonNode value) {
        if (!value.isTextual()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "文件说明应为文本");
        }
        String text = value.asText().replace("\r\n", "\n").replace('\r', LINE_FEED);
        if (text.length() > MAX_LENGTH || text.codePoints().anyMatch(DocumentDescription::invalidCharacter)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "文件说明最多 2000 字且不能包含无效控制字符");
        }
        return text.trim().isEmpty() ? "" : text;
    }

    private static boolean invalidCharacter(int codePoint) {
        if (codePoint == LINE_FEED || codePoint == TAB) {
            return false;
        }
        return Character.isISOControl(codePoint) || codePoint >= Character.MIN_SURROGATE && codePoint <= Character.MAX_SURROGATE;
    }

    static DocumentDescription read(JsonNode metadata) throws IOException {
        JsonNode saved = metadata.path(FIELD);
        if (saved.isMissingNode()) {
            return EMPTY;
        }
        JsonNode text = saved.path("text");
        String revision = saved.path("revision").asText("");
        if (!text.isTextual() || !LocalDocumentStore.validId(revision)) {
            throw new IOException("文件说明元数据无效");
        }
        try {
            return new DocumentDescription(text.asText(), revision, Instant.parse(saved.path("updatedAt").asText()));
        } catch (DateTimeParseException failure) {
            throw new IOException("文件说明更新时间无效", failure);
        }
    }

    static DocumentDescription changed(String text) {
        return new DocumentDescription(text, UUID.randomUUID().toString(), Instant.now());
    }

    void write(ObjectNode metadata) {
        metadata.putObject(FIELD).put("text", text).put("revision", revision).put("updatedAt", updatedAt.toString());
    }
}
