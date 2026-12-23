package com.onlyoffice.pdf.navigation;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.pdf.copy.PdfCopyService;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/** 校验 PDF 打开选项，打开目标只允许指定当前 PDF 的页面。@author WangYunL */
final class PdfInitialViewPlan {
    private static final Set<String> FIELDS = new HashSet<>(Arrays.asList("layout", "sidebar", "direction", "opening"));
    private static final Set<String> LAYOUTS = new HashSet<>(Arrays.asList(
        "SinglePage", "OneColumn", "TwoColumnLeft", "TwoColumnRight", "TwoPageLeft", "TwoPageRight"));
    private static final Set<String> SIDEBARS = new HashSet<>(Arrays.asList("UseNone", "UseOutlines", "UseThumbs", "UseAttachments"));
    private static final Set<String> DIRECTIONS = new HashSet<>(Arrays.asList("L2R", "R2L"));
    private static final Set<String> ZOOM = new HashSet<>(Arrays.asList("XYZ", "Fit", "FitH"));
    private static final int OPEN_FIELDS = 2;
    final Instant version;
    final JsonNode changes;

    private PdfInitialViewPlan(Instant version, JsonNode changes) {
        this.version = version;
        this.changes = changes;
    }

    static PdfInitialViewPlan read(JsonNode request) {
        Instant version = PdfCopyService.sourceVersion(request.path("sourceUpdatedAt").asText());
        JsonNode changes = request.path("changes");
        if (!changes.isObject() || changes.isEmpty() || changes.size() > FIELDS.size()) {
            throw invalid("请选择要修改的 PDF 打开选项");
        }
        changes.fieldNames().forEachRemaining(field -> {
            if (!FIELDS.contains(field)) {
                throw invalid("存在无法修改的打开选项");
            }
        });
        allowed(changes.path("layout"), LAYOUTS);
        allowed(changes.path("sidebar"), SIDEBARS);
        allowed(changes.path("direction"), DIRECTIONS);
        JsonNode opening = changes.path("opening");
        if (!opening.isMissingNode() && !opening.isNull()) {
            validateOpening(opening);
        }
        return new PdfInitialViewPlan(version, changes);
    }

    private static void allowed(JsonNode value, Set<String> options) {
        if (value.isMissingNode() || value.isNull()) {
            return;
        }
        if (!value.isTextual() || !options.contains(value.asText())) {
            throw invalid("PDF 打开选项无效");
        }
    }

    private static void validateOpening(JsonNode opening) {
        JsonNode page = opening.path("page");
        String view = opening.path("view").asText("");
        boolean validPage = page.isIntegralNumber() && page.canConvertToInt() && page.intValue() > 0;
        boolean validView = opening.isObject() && opening.size() == OPEN_FIELDS && ZOOM.contains(view);
        if (!validPage || !validView) {
            throw invalid("请选择有效的打开页和缩放方式");
        }
    }

    static ResponseStatusException invalid(String text) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, text);
    }
}
