package com.onlyoffice.editor.comparison.pdf;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.editor.comparison.ComparisonReviewNoteDraft;
import com.onlyoffice.editor.comparison.ComparisonReviewNoteStore;

import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/** PDF 页对备注沿用已有个人备注表，与核对状态分开保存。@author WangYunL */
@Service
final class PdfComparisonReviewNotes {
    private final PdfComparisonReview review;
    private final ComparisonReviewNoteStore notes;

    PdfComparisonReviewNotes(PdfComparisonReview review, ComparisonReviewNoteStore notes) {
        this.review = review;
        this.notes = notes;
    }

    Map<String, Map<String, String>> list(JsonNode body) throws IOException {
        String scope = review.scope(body);
        Map<String, Map<String, String>> result = new LinkedHashMap<>();
        try {
            notes.list(PdfComparisonReview.user(), scope).forEach((id, note) -> result.put(id, note.view()));
            return result;
        } catch (DataAccessException failure) {
            throw ComparisonReviewNoteDraft.unavailable(failure);
        }
    }

    Map<String, String> save(JsonNode body) throws IOException {
        String change = body.path("changeId").asText();
        if (!PdfComparisonReview.validPair(change)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "PDF 备注页对无效");
        }
        ComparisonReviewNoteDraft draft = ComparisonReviewNoteDraft.read(body);
        return draft.save(notes, PdfComparisonReview.user(), review.scope(body), change);
    }
}
