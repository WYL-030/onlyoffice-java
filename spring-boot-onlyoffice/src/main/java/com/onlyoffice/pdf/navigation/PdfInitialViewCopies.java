package com.onlyoffice.pdf.navigation;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.pdf.copy.PdfCopyService;
import com.onlyoffice.pdf.page.PdfNavigationTargets;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSNull;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDDestination;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Objects;

/** 修改文件目录的打开首选项，创建的打开目标不包含外部动作。@author WangYunL */
@Service
final class PdfInitialViewCopies {
    private static final COSName DIRECTION = COSName.getPDFName("Direction");
    private static final String XYZ = "XYZ";
    private static final String FIT_PAGE = "Fit";
    private static final String INTERNAL_GOTO = "GoTo";
    private static final String ATTACHMENTS = "UseAttachments";
    private static final String TWO_PAGE_PREFIX = "TwoPage";
    private static final float DOUBLE_PAGE_VERSION = 1.5f;
    private static final float ATTACHMENTS_VERSION = 1.6f;
    private final PdfCopyService copies;

    PdfInitialViewCopies(PdfCopyService copies) {
        this.copies = copies;
    }

    Summary inspect(String id, Instant version) throws IOException {
        return copies.inspect(id, version, PdfInitialViewCopies::summary);
    }

    PdfCopyService.Download create(String id, PdfInitialViewPlan plan) throws IOException {
        return copies.create(id, plan.version, "-打开方式副本", (pdf, output) -> write(pdf, output, plan.changes));
    }

    private static Summary summary(PDDocument pdf) {
        COSDictionary catalog = pdf.getDocumentCatalog().getCOSObject();
        COSDictionary preferences = catalog.getCOSDictionary(COSName.VIEWER_PREFERENCES);
        return new Summary(pdf.getNumberOfPages(), catalog.getNameAsString(COSName.PAGE_LAYOUT),
            catalog.getNameAsString(COSName.PAGE_MODE), preferences == null ? null : preferences.getNameAsString(DIRECTION),
            opening(pdf, catalog.getDictionaryObject(COSName.OPEN_ACTION)));
    }

    /** 仅解析直接目标、已命名目标和内部 GoTo，不执行或显示其它动作。@author WangYunL */
    private static Opening opening(PDDocument pdf, COSBase raw) {
        if (raw == null) {
            return null;
        }
        COSBase target = raw;
        if (raw instanceof COSDictionary) {
            COSDictionary action = (COSDictionary) raw;
            if (!INTERNAL_GOTO.equals(action.getNameAsString(COSName.S))) {
                return Opening.other();
            }
            target = action.getDictionaryObject(COSName.D);
        }
        try {
            PDDestination destination = PDDestination.create(target);
            PdfNavigationTargets.Target resolved = new PdfNavigationTargets(pdf).resolve(destination, null);
            if (resolved == null) {
                return Opening.other();
            }
            COSArray location = (COSArray) resolved.on(pdf.getPage(resolved.number - 1), null).getCOSObject();
            return new Opening(resolved.number, view(location), false);
        } catch (IOException | IllegalArgumentException failure) {
            return Opening.other();
        }
    }

    private static String view(COSArray location) {
        COSBase kind = location.getObject(1);
        if (kind instanceof COSName) {
            return ((COSName) kind).getName();
        }
        return "";
    }

    private static void write(PDDocument pdf, Path output, JsonNode adjustments) throws IOException {
        COSDictionary catalog = pdf.getDocumentCatalog().getCOSObject();
        changeName(catalog, COSName.PAGE_LAYOUT, adjustments.path("layout"));
        changeName(catalog, COSName.PAGE_MODE, adjustments.path("sidebar"));
        changeDirection(catalog, adjustments.path("direction"));
        changeOpening(pdf, catalog, adjustments.path("opening"));
        ensureVersion(pdf, adjustments);
        Summary expected = summary(pdf);
        pdf.save(output.toFile());
        try (PDDocument written = Loader.loadPDF(output.toFile(), IOUtils.createTempFileOnlyStreamCache())) {
            if (!expected.matches(summary(written))) {
                throw new IOException("PDF 打开方式副本复核失败");
            }
        }
    }

    private static void changeName(COSDictionary dictionary, COSName key, JsonNode value) {
        if (!value.isMissingNode()) {
            dictionary.setItem(key, value.isNull() ? null : COSName.getPDFName(value.asText()));
        }
    }

    private static void changeDirection(COSDictionary catalog, JsonNode value) {
        if (value.isMissingNode()) {
            return;
        }
        COSDictionary existing = catalog.getCOSDictionary(COSName.VIEWER_PREFERENCES);
        COSDictionary target = existing == null ? new COSDictionary() : existing;
        changeName(target, DIRECTION, value);
        if (target.size() == 0) {
            catalog.removeItem(COSName.VIEWER_PREFERENCES);
        } else if (existing == null) {
            catalog.setItem(COSName.VIEWER_PREFERENCES, target);
        }
    }

    private static void changeOpening(PDDocument pdf, COSDictionary catalog, JsonNode opening) {
        if (opening.isMissingNode()) {
            return;
        }
        if (opening.isNull()) {
            catalog.removeItem(COSName.OPEN_ACTION);
            return;
        }
        int page = opening.path("page").intValue();
        if (page > pdf.getNumberOfPages()) {
            throw PdfInitialViewPlan.invalid("打开页超过 PDF 总页数");
        }
        String view = opening.path("view").asText();
        COSArray target = new COSArray();
        target.add(pdf.getPage(page - 1).getCOSObject());
        target.add(COSName.getPDFName(view));
        if (!FIT_PAGE.equals(view)) {
            target.add(COSNull.NULL);
        }
        if (XYZ.equals(view)) {
            target.add(COSNull.NULL);
            target.add(COSNull.NULL);
        }
        catalog.setItem(COSName.OPEN_ACTION, target);
    }

    private static void ensureVersion(PDDocument pdf, JsonNode adjustments) {
        String layout = adjustments.path("layout").asText("");
        String sidebar = adjustments.path("sidebar").asText("");
        if (ATTACHMENTS.equals(sidebar) && pdf.getVersion() < ATTACHMENTS_VERSION) {
            pdf.setVersion(ATTACHMENTS_VERSION);
        } else if (layout.startsWith(TWO_PAGE_PREFIX) && pdf.getVersion() < DOUBLE_PAGE_VERSION) {
            pdf.setVersion(DOUBLE_PAGE_VERSION);
        }
    }

    /** 只返回文档内部位置与视图类型，无法解析时保留其它动作提示。@author WangYunL */
    static final class Opening {
        public final int page;
        public final String view;
        public final boolean other;

        private Opening(int page, String view, boolean other) {
            this.page = page;
            this.view = view;
            this.other = other;
        }

        private static Opening other() {
            return new Opening(0, "", true);
        }

        private boolean matches(Opening value) {
            return value != null && page == value.page && other == value.other && view.equals(value.view);
        }
    }

    /** 打开方式使用 PDF 目录原值，空值交由阅读器处理。@author WangYunL */
    static final class Summary {
        public final int pages;
        public final String layout;
        public final String sidebar;
        public final String direction;
        public final Opening opening;

        private Summary(int pages, String layout, String sidebar, String direction, Opening opening) {
            this.pages = pages;
            this.layout = layout;
            this.sidebar = sidebar;
            this.direction = direction;
            this.opening = opening;
        }

        private boolean matches(Summary value) {
            boolean sameOpening = opening == null ? value.opening == null : opening.matches(value.opening);
            return pages == value.pages && Objects.equals(layout, value.layout) && Objects.equals(sidebar, value.sidebar)
                && Objects.equals(direction, value.direction) && sameOpening;
        }
    }
}
