package com.onlyoffice.pdf.annotation;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.pdf.copy.PdfCopyService;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Set;

/** 选中的页码均以源 PDF 的物理次序为准。@author WangYunL */
final class PdfLinkCopyPlan {
    static final int MAX_PAGES = 2000;
    final Instant version;
    final Set<Integer> pages;

    private PdfLinkCopyPlan(Instant version, Set<Integer> pages) {
        this.version = version;
        this.pages = pages;
    }

    static PdfLinkCopyPlan read(JsonNode request) {
        Instant version = PdfCopyService.sourceVersion(request.path("sourceUpdatedAt").asText());
        JsonNode selected = request.path("pages");
        if (!selected.isArray() || selected.isEmpty() || selected.size() > MAX_PAGES) {
            throw invalidPages();
        }
        Set<Integer> pages = new LinkedHashSet<>(selected.size());
        for (JsonNode item : selected) {
            if (!item.isIntegralNumber() || !item.canConvertToInt()) {
                throw invalidPages();
            }
            int page = item.intValue();
            if (page < 1 || page > MAX_PAGES || !pages.add(page)) {
                throw invalidPages();
            }
        }
        return new PdfLinkCopyPlan(version, pages);
    }

    static ResponseStatusException invalidPages() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择实际含有可取消外链的页面");
    }
}
