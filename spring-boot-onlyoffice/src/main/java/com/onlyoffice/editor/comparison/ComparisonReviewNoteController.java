package com.onlyoffice.editor.comparison;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.document.version.DocumentRevisionLibrary;
import com.onlyoffice.editor.EditorSessions;
import com.onlyoffice.editor.OnlyOfficeEditorService;
import com.onlyoffice.report.ReportDocumentAccess;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.Map;

/** 在实际已授权的 Word 比较中读取和编辑个人核对备注。@author WangYunL */
@RestController
@RequestMapping("/api/onlyoffice/compare/review-notes")
class ComparisonReviewNoteController {
    private final LocalDocumentStore store;
    private final ReportDocumentAccess access;
    private final DocumentRevisionLibrary revisions;
    private final OnlyOfficeEditorService editor;
    private final ComparisonReviewNoteService notes;

    ComparisonReviewNoteController(LocalDocumentStore store, ReportDocumentAccess access, DocumentRevisionLibrary revisions,
                                   OnlyOfficeEditorService editor, ComparisonReviewNoteService notes) {
        this.store = store;
        this.access = access;
        this.revisions = revisions;
        this.editor = editor;
        this.notes = notes;
    }

    @PostMapping
    Map<String, Map<String, String>> list(@RequestBody JsonNode request) throws IOException {
        return notes.list(sources(request));
    }

    @PostMapping("/save")
    Map<String, String> save(@RequestBody JsonNode request) throws IOException {
        return notes.save(sources(request), request);
    }

    private EditorSessions.PreviewPair sources(JsonNode request) throws IOException {
        return ComparisonDocuments.previewSources(request, store, access, revisions, editor);
    }
}
