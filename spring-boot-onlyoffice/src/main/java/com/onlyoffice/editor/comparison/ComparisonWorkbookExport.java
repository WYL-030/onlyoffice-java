package com.onlyoffice.editor.comparison;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.editor.ComparisonChangeTarget;
import com.onlyoffice.editor.EditorSessions;
import com.onlyoffice.editor.MarkedComparisonPreviews;
import com.onlyoffice.web.DownloadResponses;
import com.onlyoffice.word.comparison.ComparisonNavigation;
import com.onlyoffice.word.comparison.ComparisonSearchWindow;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.servlet.http.HttpServletResponse;

/** 从经授权的标记清单读取所选条目，以及当前用户的可选核对信息。@author WangYunL */
@Service
final class ComparisonWorkbookExport {
    private final MarkedComparisonPreviews marked;
    private final ComparisonReviewService review;
    private final ComparisonReviewNoteService notes;
    private final ComparisonChangeTarget targets;

    ComparisonWorkbookExport(MarkedComparisonPreviews marked, ComparisonReviewService review, ComparisonReviewNoteService notes,
                             ComparisonChangeTarget targets) {
        this.marked = marked;
        this.review = review;
        this.notes = notes;
        this.targets = targets;
    }

    void download(EditorSessions.PreviewPair source, JsonNode body, HttpServletResponse response) throws IOException {
        EditorSessions.MarkedPair copies = marked.markedFiles(source);
        ComparisonNavigation manifest = copies.manifest;
        List<Map<String, String>> changes = manifest.getChanges();
        ComparisonWorkbookRequest options = new ComparisonWorkbookRequest(body, changes.size());
        List<ComparisonWorkbookWriter.Entry> selection = selectedEntries(source, copies, changes, options.ids);
        Map<String, Map<String, ComparisonSearchWindow>> hits = options.search.isMissingNode()
            ? Collections.emptyMap() : ComparisonChangeSearch.find(manifest, options.search);
        if (!options.search.isMissingNode() && !hits.keySet().containsAll(options.ids)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "查找条件与所选差异不一致，请重新选择");
        }
        Set<String> reviewed = options.includeReview ? new HashSet<>(review.list(source)) : Collections.emptySet();
        Map<String, Map<String, String>> ownNotes = options.includeNotes ? notes.list(source) : Collections.emptyMap();
        Path output = Files.createTempFile("word-compare-review-", ".xlsx");
        try {
            String originalName = source.original.document.getName();
            String revisedName = source.revised.document.getName();
            ComparisonWorkbookWriter.write(output, new ComparisonWorkbookWriter.Data(originalName, revisedName, changes.size(),
                options, selection, reviewed, ownNotes, hits));
            int extension = revisedName.lastIndexOf('.');
            String name = extension < 0 ? revisedName : revisedName.substring(0, extension);
            String suffix = options.selectedOnly ? "-已选差异核对表.xlsx" : "-差异核对表.xlsx";
            DownloadResponses.sendAttachment(response, name + suffix,
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", output);
        } finally {
            Files.deleteIfExists(output);
        }
    }

    /** 从完整清单保留原序号和顺序，服务端复核所有提交的编号。@author WangYunL */
    private List<ComparisonWorkbookWriter.Entry> selectedEntries(EditorSessions.PreviewPair source, EditorSessions.MarkedPair copies,
                                                                  List<Map<String, String>> changes, Set<String> ids) throws IOException {
        List<ComparisonWorkbookWriter.Entry> entries = new ArrayList<>(ids.size());
        int ordinal = 0;
        for (Map<String, String> change : changes) {
            ordinal++;
            if (ids.contains(change.get("id"))) {
                entries.add(new ComparisonWorkbookWriter.Entry(ordinal, change, targets.fingerprint(source, copies, change)));
            }
        }
        if (entries.size() != ids.size()) {
            throw ComparisonWorkbookRequest.invalidSelection();
        }
        return entries;
    }
}
