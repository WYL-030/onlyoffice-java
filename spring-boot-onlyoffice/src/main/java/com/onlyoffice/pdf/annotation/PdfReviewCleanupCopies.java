package com.onlyoffice.pdf.annotation;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.pdf.copy.PdfCopyService;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.Semaphore;
import java.util.stream.Collectors;

/** 按物理页移除可清理的审阅批注组。@author WangYunL */
@Service
final class PdfReviewCleanupCopies {
    private final PdfCopyService copies;
    private final Semaphore slot = new Semaphore(1);

    PdfReviewCleanupCopies(PdfCopyService copies) {
        this.copies = copies;
    }

    List<PageReview> inspect(String id, Instant version) throws IOException {
        acquire();
        try {
            return copies.inspect(id, version, pdf -> report(PdfReviewAnnotationGroups.read(pdf)));
        } finally {
            slot.release();
        }
    }

    PdfCopyService.Download create(String id, JsonNode request) throws IOException {
        Instant version = PdfCopyService.sourceVersion(request.path("sourceUpdatedAt").asText());
        Set<Integer> pages = selected(request.path("pages"));
        acquire();
        try {
            return copies.create(id, version, "-审阅批注清理副本", (pdf, output) -> write(pdf, output, pages));
        } finally {
            slot.release();
        }
    }

    private void acquire() {
        if (!slot.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "已有 PDF 正在清理审阅批注");
        }
    }

    private static Set<Integer> selected(JsonNode values) {
        int maximum = PdfReviewAnnotationGroups.MAX_PAGES;
        if (!values.isArray() || values.isEmpty() || values.size() > maximum) {
            throw invalid("请选择待清理的页面");
        }
        Set<Integer> pages = new HashSet<>(values.size());
        for (JsonNode item : values) {
            int page = item.asInt(-1);
            if (!item.isIntegralNumber() || !item.canConvertToInt() || page < 1 || page > maximum || !pages.add(page)) {
                throw invalid("请选择不重复的有效物理页码");
            }
        }
        return pages;
    }

    private static List<PageReview> report(List<PdfReviewAnnotationGroups.Group> groups) {
        Map<Integer, PageReview> pages = new TreeMap<>();
        for (PdfReviewAnnotationGroups.Group group : groups) {
            if (!group.reviewGroup) {
                continue;
            }
            for (PdfReviewAnnotationGroups.Item item : group.items) {
                if (!item.review && !item.popup) {
                    continue;
                }
                PageReview result = pages.computeIfAbsent(item.page, PageReview::new);
                if (group.protectedGroup) {
                    result.retained++;
                } else {
                    result.eligible++;
                }
            }
            if (!group.protectedGroup && group.pages.size() > 1) {
                for (Integer page : group.pages) {
                    PageReview result = pages.get(page);
                    result.related.addAll(group.pages);
                    result.related.remove(page);
                }
            }
        }
        return new ArrayList<>(pages.values());
    }

    private static void write(PDDocument pdf, Path output, Set<Integer> selected) throws IOException {
        Set<COSDictionary> removed = selectGroups(PdfReviewAnnotationGroups.read(pdf), selected);
        for (PDPage page : pdf.getPages()) {
            List<PDAnnotation> annotations = page.getAnnotations();
            List<PDAnnotation> kept = new ArrayList<>(annotations.size());
            for (PDAnnotation item : annotations) {
                if (!removed.contains(item.getCOSObject())) {
                    kept.add(item);
                }
            }
            if (kept.size() != annotations.size()) {
                page.setAnnotations(kept);
            }
        }
        pdf.save(output.toFile());
        try (PDDocument written = Loader.loadPDF(output.toFile(), IOUtils.createTempFileOnlyStreamCache())) {
            boolean remaining = report(PdfReviewAnnotationGroups.read(written)).stream()
                .anyMatch(page -> selected.contains(page.page) && page.eligible > 0);
            if (remaining || written.getNumberOfPages() != pdf.getNumberOfPages()) {
                throw new IOException("审阅批注清理副本复核失败");
            }
        }
    }

    private static Set<COSDictionary> selectGroups(List<PdfReviewAnnotationGroups.Group> groups, Set<Integer> selected) {
        Set<COSDictionary> removed = Collections.newSetFromMap(new IdentityHashMap<>());
        Set<Integer> allowed = new HashSet<>(selected.size());
        for (PdfReviewAnnotationGroups.Group group : groups) {
            if (!group.reviewGroup || group.protectedGroup || Collections.disjoint(group.pages, selected)) {
                continue;
            }
            if (!selected.containsAll(group.pages)) {
                Set<Integer> missing = new TreeSet<>(group.pages);
                missing.removeAll(selected);
                String related = missing.stream().map(String::valueOf).collect(Collectors.joining("、"));
                throw invalid("所选讨论关联其它页面，请同时选择第 " + related + " 页");
            }
            allowed.addAll(group.pages);
            for (PdfReviewAnnotationGroups.Item item : group.items) {
                removed.add(item.annotation);
            }
        }
        if (!allowed.containsAll(selected)) {
            throw invalid("所选页面中存在没有可清理审阅批注的页");
        }
        return removed;
    }

    private static ResponseStatusException invalid(String text) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, text);
    }

    /** 按页提供清理数量与需要一同选择的其它页。@author WangYunL */
    static final class PageReview {
        public final int page;
        public final Set<Integer> related = new TreeSet<>();
        public int eligible;
        public int retained;

        private PageReview(int page) {
            this.page = page;
        }
    }
}
