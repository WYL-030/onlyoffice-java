package com.onlyoffice.editor.comparison;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.storage.DocumentDigest;
import com.onlyoffice.editor.EditorSessions;
import com.onlyoffice.editor.MarkedComparisonPreviews;
import com.onlyoffice.security.SessionIdentity;

import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/** 将个人备注绑定到有序快照和已验证的条目，与核对进度使用同样的稳定指纹。@author WangYunL */
@Service
class ComparisonReviewNoteService {
    private final ComparisonReviewNoteStore notes;
    private final MarkedComparisonPreviews marked;
    private final ComparisonReviewService review;

    ComparisonReviewNoteService(ComparisonReviewNoteStore notes, MarkedComparisonPreviews marked, ComparisonReviewService review) {
        this.notes = notes;
        this.marked = marked;
        this.review = review;
    }

    Map<String, Map<String, String>> list(EditorSessions.PreviewPair source) throws IOException {
        EditorSessions.MarkedPair copies = marked.markedFiles(source);
        Set<String> groups = new LinkedHashSet<>();
        for (Map<String, String> change : copies.manifest.getChanges()) {
            groups.add(ComparisonReviewService.group(change));
        }
        Map<String, Map<String, String>> result = new LinkedHashMap<>();
        String user = user();
        try {
            for (String group : groups) {
                String key = review.key(source, copies, group);
                notes.list(user, key).forEach((id, note) -> result.put(id, note.view()));
            }
            return result;
        } catch (DataAccessException failure) {
            throw ComparisonReviewNoteDraft.unavailable(failure);
        }
    }

    Map<String, String> save(EditorSessions.PreviewPair source, JsonNode request) throws IOException {
        ComparisonReviewNoteDraft draft = ComparisonReviewNoteDraft.read(request);
        String id = request.path("changeId").asText("");
        EditorSessions.MarkedPair copies = marked.markedFiles(source);
        Map<String, String> selected = copies.manifest.getChanges().stream().filter(change -> id.equals(change.get("id"))).findFirst()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "该差异不属于此比较清单"));
        String key = review.key(source, copies, ComparisonReviewService.group(selected));
        return draft.save(notes, user(), key, id);
    }

    private static String user() {
        return DocumentDigest.sha256(SessionIdentity.username());
    }

}
