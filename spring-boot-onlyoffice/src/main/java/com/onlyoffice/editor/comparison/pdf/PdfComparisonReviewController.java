package com.onlyoffice.editor.comparison.pdf;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.file.Files;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import javax.servlet.http.HttpServletResponse;

/** PDF 原稿快照及当前账号的页对核对入口。@author WangYunL */
@RestController
@RequestMapping("/api/pdf-comparison")
final class PdfComparisonReviewController {
    private final PdfComparisonReview review;
    private final PdfComparisonReviewNotes notes;
    private final PdfComparisonPosition position;

    PdfComparisonReviewController(PdfComparisonReview review, PdfComparisonReviewNotes notes, PdfComparisonPosition position) {
        this.review = review;
        this.notes = notes;
        this.position = position;
    }

    @GetMapping("/sources/{id}")
    void source(@PathVariable("id") String id, HttpServletResponse response) throws IOException {
        try (PdfComparisonReview.Snapshot snapshot = review.capture(id)) {
            response.setContentType(MediaType.APPLICATION_PDF_VALUE);
            response.setHeader(HttpHeaders.CACHE_CONTROL, CacheControl.noStore().getHeaderValue());
            response.setHeader("X-Content-Type-Options", "nosniff");
            response.setHeader("X-Frame-Options", "SAMEORIGIN");
            response.setHeader("X-Office-Pdf-Review-Proof", snapshot.proof);
            response.setContentLengthLong(Files.size(snapshot.file));
            Files.copy(snapshot.file, response.getOutputStream());
        }
    }

    @PostMapping("/review-progress")
    Map<String, List<String>> list(@RequestBody JsonNode body) throws IOException {
        return Collections.singletonMap("reviewedIds", review.list(body));
    }

    @PostMapping("/review-progress/change")
    void change(@RequestBody JsonNode body) throws IOException {
        review.set(body);
    }

    @PostMapping("/review-progress/batch")
    void batch(@RequestBody JsonNode body) throws IOException {
        review.setBatch(body);
    }

    @PostMapping("/review-notes")
    Map<String, Map<String, String>> listNotes(@RequestBody JsonNode body) throws IOException {
        return notes.list(body);
    }

    @PostMapping("/review-notes/save")
    Map<String, String> saveNote(@RequestBody JsonNode body) throws IOException {
        return notes.save(body);
    }

    @PostMapping("/reading-position")
    Map<String, String> readingPosition(@RequestBody JsonNode body) throws IOException {
        return Collections.singletonMap("changeId", position.read(body));
    }

    @PostMapping("/reading-position/save")
    void saveReadingPosition(@RequestBody JsonNode body) throws IOException {
        position.save(body);
    }
}
