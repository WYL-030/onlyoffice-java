package com.onlyoffice.editor.comparison;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.storage.DocumentDigest;
import com.onlyoffice.editor.EditorSessions;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;

/** 页对指纹绑定当前授权的两份原件及两侧页码，不与临时编辑器凭据绑定。@author WangYunL */
final class ComparisonPageLink {
    private static final int MAX_PAGE = 99999999;
    private static final String ORIGINALS = "originals";
    private static final String MARKED = "marked";

    private ComparisonPageLink() {
    }

    static String fingerprint(EditorSessions.PreviewPair pair, JsonNode request) throws IOException {
        int original = page(request.path("originalPage"));
        int revised = page(request.path("revisedPage"));
        String context = marked(request.path("view")) ? "word-marked-page-pair-v1" : "word-page-pair-v1";
        return DocumentDigest.sha256(context + '\n' + DocumentDigest.sha256(pair.original.snapshot)
            + '\n' + DocumentDigest.sha256(pair.revised.snapshot) + '\n' + original + '\n' + revised);
    }

    /** 保留既有原文指纹，标记视图使用独立版本标识。@author WangYunL */
    static boolean marked(JsonNode view) {
        if (view.isMissingNode() || ORIGINALS.equals(view.asText())) {
            return false;
        }
        if (MARKED.equals(view.asText())) {
            return true;
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Word 页对链接视图无效");
    }

    static int page(JsonNode node) {
        if (!node.isIntegralNumber() || !node.canConvertToInt() || node.intValue() < 1 || node.intValue() > MAX_PAGE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Word 页对链接页码无效");
        }
        return node.intValue();
    }
}
