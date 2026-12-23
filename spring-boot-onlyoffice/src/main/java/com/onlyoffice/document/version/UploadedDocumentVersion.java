package com.onlyoffice.document.version;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.onlyoffice.document.storage.LocalDocumentStore;

import java.io.IOException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Objects;

/** 本地上传记录和新文档内容一起发布，后续改名或在线保存时仍保留首次上传信息。@author WangYunL */
public final class UploadedDocumentVersion {
    final String sourceId;
    final String sourceDigest;
    final Instant sourceTime;
    final long sourceSize;
    final String digest;
    /** 上传版本的字节数，仅供内部处理，不写入 JSON。@author WangYunL 2026-12-23 */
    @JsonIgnore
    public final long size;
    final String operator;
    final Instant time;
    @JsonIgnore
    public final String name;
    final String inputName;
    final String note;

    UploadedDocumentVersion(LocalDocumentStore.Document source, String sourceDigest, String digest, long size,
                            String operator, String name, String inputName, String note) {
        this(source.getId(), sourceDigest, source.getUpdatedAt(), source.getSize(), digest, size,
            operator, Instant.now(), name, inputName, note);
    }

    private UploadedDocumentVersion(String sourceId, String sourceDigest, Instant sourceTime, long sourceSize, String digest,
                                    long size, String operator, Instant time, String name, String inputName, String note) {
        this.sourceId = sourceId;
        this.sourceDigest = sourceDigest;
        this.sourceTime = sourceTime;
        this.sourceSize = sourceSize;
        this.digest = digest;
        this.size = size;
        this.operator = operator;
        this.time = time;
        this.name = name;
        this.inputName = inputName;
        this.note = note;
    }

    public static UploadedDocumentVersion read(JsonNode metadata) throws IOException {
        JsonNode node = metadata.path("uploadedVersion");
        if (node.isMissingNode()) {
            return null;
        }
        try {
            return new UploadedDocumentVersion(node.path("sourceId").asText(), node.path("sourceDigest").asText(),
                Instant.parse(node.path("sourceTime").asText()), node.path("sourceSize").asLong(), node.path("digest").asText(),
                node.path("size").asLong(), node.path("operator").asText(), Instant.parse(node.path("time").asText()),
                node.path("name").asText(), node.path("inputName").asText(), node.path("note").asText());
        } catch (DateTimeParseException failure) {
            throw new IOException("本地上传版本的时间信息无效", failure);
        }
    }

    public void write(ObjectNode metadata) {
        metadata.putObject("uploadedVersion").put("sourceId", sourceId).put("sourceDigest", sourceDigest)
            .put("sourceTime", sourceTime.toString()).put("sourceSize", sourceSize).put("digest", digest).put("size", size)
            .put("operator", operator).put("time", time.toString()).put("name", name).put("inputName", inputName).put("note", note);
    }

    /** 比较首次提交的参数，而非后来可能被改名或编辑的文件状态。@author WangYunL */
    boolean sameUpload(UploadedDocumentVersion other) {
        return equalsIdentity(other) && Objects.equals(name, other.name) && Objects.equals(inputName, other.inputName)
            && Objects.equals(note, other.note);
    }

    private boolean equalsIdentity(UploadedDocumentVersion other) {
        return Objects.equals(sourceId, other.sourceId) && Objects.equals(sourceDigest, other.sourceDigest)
            && Objects.equals(digest, other.digest) && Objects.equals(operator, other.operator);
    }

    ObjectNode uploaded(String id) {
        return JsonNodeFactory.instance.objectNode().put("key", "uploaded-" + id).put("saveMode", "uploadedVersion")
            .put("status", "SAVED").put("sourceFileId", sourceId).put("newFileId", id).put("contentHash", digest)
            .put("updateTime", time.toString()).put("operatorName", operator).put("fileSize", size)
            .put("versionName", name).put("uploadFileName", inputName).put("versionNote", note);
    }

    ObjectNode baseline() {
        return JsonNodeFactory.instance.objectNode().put("key", "baseline-" + sourceId + "-" + sourceDigest)
            .put("saveMode", "uploadBaseline").put("status", "SAVED").put("newFileId", sourceId).put("contentHash", sourceDigest)
            .put("updateTime", sourceTime.toString()).put("fileSize", sourceSize);
    }
}
