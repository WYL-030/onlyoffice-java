package com.onlyoffice.pdf.annotation;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.pdf.copy.PdfCopyService;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.HashSet;
import java.util.Set;

/** 选择要固定批注的源 PDF 页码。@author WangYunL */
final class PdfAnnotationFlattenPlan {
    static final int MAX_PAGES = 1000;
    final Instant version;
    final Set<Integer> pages;

    private PdfAnnotationFlattenPlan(Instant version, Set<Integer> pages) {
        this.version = version;
        this.pages = pages;
    }

    static PdfAnnotationFlattenPlan read(JsonNode request) {
        Instant version = PdfCopyService.sourceVersion(request.path("sourceUpdatedAt").asText());
        JsonNode selected = request.path("pages");
        if (!selected.isArray() || selected.isEmpty() || selected.size() > MAX_PAGES) {
            throw invalid();
        }
        Set<Integer> pages = new HashSet<>(selected.size());
        for (JsonNode node : selected) {
            if (!node.isIntegralNumber() || !node.canConvertToInt()) {
                throw invalid();
            }
            int page = node.intValue();
            if (page < 1 || page > MAX_PAGES || !pages.add(page)) {
                throw invalid();
            }
        }
        return new PdfAnnotationFlattenPlan(version, pages);
    }

    static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择实际含有可固定标记的页面");
    }
}
