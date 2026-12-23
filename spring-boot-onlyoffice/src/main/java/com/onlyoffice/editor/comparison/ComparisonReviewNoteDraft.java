package com.onlyoffice.editor.comparison;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/** Word 与 PDF 的个人核对备注共用输入和并发版本约束。@author WangYunL */
public final class ComparisonReviewNoteDraft {
    private static final int MAX_TEXT = 1000;
    private static final Pattern VERSION = Pattern.compile("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}");
    private final String expected;
    private final String text;

    private ComparisonReviewNoteDraft(String expected, String text) {
        this.expected = expected;
        this.text = text;
    }

    public static ComparisonReviewNoteDraft read(JsonNode request) {
        JsonNode body = request.path("text");
        JsonNode version = request.path("expectedVersion");
        if (!body.isTextual() || !version.isTextual() || body.textValue().length() > MAX_TEXT) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "核对备注最多 1000 个字符");
        }
        String expected = version.textValue();
        if (!expected.isEmpty() && !VERSION.matcher(expected).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "备注版本无效");
        }
        return new ComparisonReviewNoteDraft(expected, body.textValue().replace("\r\n", "\n").replace('\r', '\n').trim());
    }

    public Map<String, String> save(ComparisonReviewNoteStore notes, String user, String scope, String change) {
        ComparisonReviewNoteStore.Note note = new ComparisonReviewNoteStore.Note(text, UUID.randomUUID().toString());
        try {
            if (!notes.save(user, scope, change, expected, note)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "备注已在其他窗口更新，请读取最新版本");
            }
            return note.view();
        } catch (DataAccessException failure) {
            throw unavailable(failure);
        }
    }

    public static ResponseStatusException unavailable(DataAccessException cause) {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "核对备注暂不可用，请检查对应的数据库建表脚本", cause);
    }
}
