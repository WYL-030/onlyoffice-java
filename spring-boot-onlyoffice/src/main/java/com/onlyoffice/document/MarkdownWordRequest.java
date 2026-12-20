package com.onlyoffice.document;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** 校验新建 Word 使用的 Markdown 内容、文件名和重试标识。@author WangYunL */
final class MarkdownWordRequest {
    private static final int MAX_TEXT = 65536;
    private static final String BOM = "\uFEFF";
    final String name;
    final String text;
    final String operationId;
    final String folder;

    private MarkdownWordRequest(String name, String text, String operationId, String folder) {
        this.name = name;
        this.text = text;
        this.operationId = operationId;
        this.folder = folder;
    }

    static MarkdownWordRequest read(JsonNode body) {
        JsonNode source = body.path("text");
        if (!source.isTextual()) {
            throw invalid("请输入 Markdown 文本");
        }
        String text = source.textValue();
        if (text.startsWith(BOM)) {
            text = text.substring(1);
        }
        if (text.length() > MAX_TEXT) {
            throw invalid("Markdown 文本最多 65536 个字符");
        }
        boolean blank = text.codePoints().allMatch(code -> Character.isWhitespace(code) || Character.isSpaceChar(code));
        if (blank || text.codePoints().anyMatch(MarkdownWordRequest::unsupportedCharacter)) {
            throw invalid("Markdown 不能为空，也不能包含不受支持的控制字符");
        }
        String name = BlankOfficeFiles.fileName(body.path("name").asText(""), DocumentFormat.DOCX);
        String operationId = LibraryFolderRequests.uuid(body.path("operationId").asText(""));
        String folder = body.path("folderId").asText("");
        return new MarkdownWordRequest(name, text, operationId,
            folder.isEmpty() ? LibraryFolderStore.ROOT : LibraryFolderRequests.uuid(folder));
    }

    static boolean unsupportedCharacter(int code) {
        return code != '\t' && code != '\n' && code != '\r'
            && (Character.isISOControl(code) || code == 0xfffe || code == 0xffff
                || (code >= Character.MIN_SURROGATE && code <= Character.MAX_SURROGATE));
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
