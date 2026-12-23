package com.onlyoffice.pdf.annotation;

import com.onlyoffice.pdf.copy.PdfCopyService;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Semaphore;

/** 固定选中页上有正常外观且独立的批注，保留不适用的标记。@author WangYunL */
@Service
final class PdfAnnotationFlattenCopies {
    private static final int MAX_ANNOTATIONS = 10000;
    private static final COSName REPLY = COSName.getPDFName("IRT");
    private static final COSName PARENT = COSName.getPDFName("Parent");
    private final PdfCopyService copies;
    private final Semaphore slot = new Semaphore(1);

    PdfAnnotationFlattenCopies(PdfCopyService copies) {
        this.copies = copies;
    }

    List<PageMarks> inspect(String id, Instant version) throws IOException {
        acquire();
        try {
            return copies.inspect(id, version, PdfAnnotationFlattenCopies::scan);
        } finally {
            slot.release();
        }
    }

    PdfCopyService.Download create(String id, PdfAnnotationFlattenPlan plan) throws IOException {
        acquire();
        try {
            return copies.create(id, plan.version, "-批注固定副本", (pdf, output) -> write(pdf, output, plan.pages));
        } finally {
            slot.release();
        }
    }

    private void acquire() {
        if (!slot.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "另一份 PDF 正在处理批注");
        }
    }

    /** 跨页查找回复或弹窗引用，避免固定一条仍被引用的批注。@author WangYunL */
    private static Set<COSBase> protectedMarks(PDDocument pdf) throws IOException {
        if (pdf.getNumberOfPages() > PdfAnnotationFlattenPlan.MAX_PAGES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "批注固定支持最多 1000 页的 PDF");
        }
        Set<COSBase> protectedMarks = Collections.newSetFromMap(new IdentityHashMap<>());
        int total = 0;
        for (PDPage page : pdf.getPages()) {
            for (PDAnnotation mark : page.getAnnotations()) {
                if (++total > MAX_ANNOTATIONS) {
                    throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "PDF 批注总量过大");
                }
                COSDictionary dictionary = mark.getCOSObject();
                COSBase reply = dictionary.getDictionaryObject(REPLY);
                COSBase parent = dictionary.getDictionaryObject(PARENT);
                if (reply instanceof COSDictionary) {
                    protectedMarks.add(reply);
                }
                if ("Popup".equals(mark.getSubtype()) && parent instanceof COSDictionary) {
                    protectedMarks.add(parent);
                }
            }
        }
        return protectedMarks;
    }

    private static List<PageMarks> scan(PDDocument pdf) throws IOException {
        Set<COSBase> protectedMarks = protectedMarks(pdf);
        List<PageMarks> results = new ArrayList<>();
        int number = 0;
        for (PDPage page : pdf.getPages()) {
            PageMarks marks = new PageMarks(++number);
            for (PDAnnotation mark : page.getAnnotations()) {
                if (appearance(mark, protectedMarks) != null) {
                    marks.eligible++;
                } else if (PdfFlattenAnnotationAppearance.isMarkup(mark)) {
                    marks.skipped++;
                }
            }
            if (marks.eligible > 0 || marks.skipped > 0) {
                results.add(marks);
            }
        }
        return results;
    }

    private static PdfFlattenAnnotationAppearance appearance(PDAnnotation mark, Set<COSBase> protectedMarks) {
        return protectedMarks.contains(mark.getCOSObject()) ? null : PdfFlattenAnnotationAppearance.read(mark);
    }

    private static void write(PDDocument pdf, Path output, Set<Integer> selected) throws IOException {
        Set<COSBase> protectedMarks = protectedMarks(pdf);
        for (Integer page : selected) {
            if (page > pdf.getNumberOfPages() || !flattenPage(pdf, pdf.getPage(page - 1), protectedMarks)) {
                throw PdfAnnotationFlattenPlan.invalid();
            }
        }
        pdf.save(output.toFile());
        try (PDDocument written = Loader.loadPDF(output.toFile(), IOUtils.createTempFileOnlyStreamCache())) {
            boolean remaining = scan(written).stream().anyMatch(page -> page.eligible > 0 && selected.contains(page.page));
            if (remaining || written.getNumberOfPages() != pdf.getNumberOfPages()) {
                throw new IOException("批注固定副本复核失败");
            }
        }
    }

    private static boolean flattenPage(PDDocument pdf, PDPage page, Set<COSBase> protectedMarks) throws IOException {
        List<PDAnnotation> kept = new ArrayList<>();
        List<PdfFlattenAnnotationAppearance> drawings = new ArrayList<>();
        for (PDAnnotation mark : page.getAnnotations()) {
            PdfFlattenAnnotationAppearance drawing = appearance(mark, protectedMarks);
            if (drawing == null) {
                kept.add(mark);
            } else {
                drawings.add(drawing);
            }
        }
        if (drawings.isEmpty()) {
            return false;
        }
        try (PDPageContentStream stream = new PDPageContentStream(pdf, page, PDPageContentStream.AppendMode.APPEND, true, true)) {
            for (PdfFlattenAnnotationAppearance drawing : drawings) {
                drawing.draw(stream);
            }
        }
        page.setAnnotations(kept);
        return true;
    }

    /** 以物理页为单位报告可固定及将保留的标记数。@author WangYunL */
    static final class PageMarks {
        public final int page;
        public int eligible;
        public int skipped;

        private PageMarks(int page) {
            this.page = page;
        }
    }
}
