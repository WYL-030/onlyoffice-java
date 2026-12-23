package com.onlyoffice.editor.comparison;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.storage.DocumentDigest;

/** 两侧保留用户选择的文件标识及归档摘要，历史快照本身没有普通文件标识。@author WangYunL */
final class ComparisonSelection {
    final String originalFileId;
    final String originalRevisionId;
    final String revisedFileId;
    final String revisedRevisionId;

    ComparisonSelection(String originalFileId, String originalRevisionId, String revisedFileId, String revisedRevisionId) {
        this.originalFileId = originalFileId;
        this.originalRevisionId = originalRevisionId == null ? "" : originalRevisionId;
        this.revisedFileId = revisedFileId;
        this.revisedRevisionId = revisedRevisionId == null ? "" : revisedRevisionId;
    }

    static ComparisonSelection from(JsonNode request) {
        return new ComparisonSelection(request.path("originalFileId").asText("").trim(), request.path("originalRevisionId").asText("").trim(),
            request.path("revisedFileId").asText("").trim(), request.path("revisedRevisionId").asText("").trim());
    }

    /** 调换文件时连同各自的历史摘要一起调换。@author WangYunL */
    ComparisonSelection reversed() {
        return new ComparisonSelection(revisedFileId, revisedRevisionId, originalFileId, originalRevisionId);
    }

    /** 仅供已经通过源文档校验的有序选择生成个人记录键。@author WangYunL */
    String pairKey() {
        return DocumentDigest.sha256(String.join("\n", originalFileId, originalRevisionId, revisedFileId, revisedRevisionId));
    }
}
