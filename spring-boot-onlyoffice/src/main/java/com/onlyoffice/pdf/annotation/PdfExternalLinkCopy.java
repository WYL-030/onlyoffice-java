package com.onlyoffice.pdf.annotation;

import com.onlyoffice.pdf.copy.PdfCopyService;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Semaphore;
import java.util.stream.Collectors;

/** 取消指定页的 URI 或外部 PDF 跳转注释，保持页面内容及其它注释。@author WangYunL */
@Service
final class PdfExternalLinkCopy {
    private final PdfCopyService copies;
    private final Semaphore slots = new Semaphore(1);

    PdfExternalLinkCopy(PdfCopyService copies) {
        this.copies = copies;
    }

    List<PageLinks> inspect(String id, Instant version) throws IOException {
        acquire();
        try {
            return copies.inspect(id, version, PdfExternalLinkCopy::scan);
        } finally {
            slots.release();
        }
    }

    PdfCopyService.Download download(String id, PdfLinkCopyPlan plan) throws IOException {
        acquire();
        try {
            return copies.create(id, plan.version, "-取消外链副本", (pdf, output) -> rewrite(pdf, output, plan.pages));
        } finally {
            slots.release();
        }
    }

    private void acquire() {
        if (!slots.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "已有 PDF 正在处理外链");
        }
    }

    private static List<PageLinks> scan(PDDocument pdf) throws IOException {
        if (pdf.getNumberOfPages() > PdfLinkCopyPlan.MAX_PAGES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "取消外链支持最多 2000 页的 PDF");
        }
        List<PageLinks> pages = new ArrayList<>();
        int number = 0;
        for (PDPage page : pdf.getPages()) {
            PageLinks current = new PageLinks(++number);
            for (PDAnnotation annotation : page.getAnnotations()) {
                String action = externalAction(annotation);
                if ("URI".equals(action)) {
                    current.web++;
                } else if ("GoToR".equals(action)) {
                    current.remote++;
                }
            }
            if (current.web > 0 || current.remote > 0) {
                pages.add(current);
            }
        }
        return pages;
    }

    private static void rewrite(PDDocument pdf, Path output, Set<Integer> selected) throws IOException {
        List<PageLinks> original = scan(pdf);
        Set<Integer> eligible = original.stream().map(page -> page.page).collect(Collectors.toSet());
        if (!eligible.containsAll(selected)) {
            throw PdfLinkCopyPlan.invalidPages();
        }
        int number = 0;
        for (PDPage page : pdf.getPages()) {
            if (selected.contains(++number)) {
                List<PDAnnotation> kept = page.getAnnotations().stream()
                    .filter(annotation -> externalAction(annotation).isEmpty()).collect(Collectors.toList());
                page.setAnnotations(kept);
            }
        }
        pdf.save(output.toFile());
        try (PDDocument copy = Loader.loadPDF(output.toFile(), IOUtils.createTempFileOnlyStreamCache())) {
            List<PageLinks> expected = original.stream().filter(page -> !selected.contains(page.page)).collect(Collectors.toList());
            List<PageLinks> remaining = scan(copy);
            if (copy.getNumberOfPages() != pdf.getNumberOfPages() || !samePages(expected, remaining)) {
                throw new IOException("PDF 外链副本复核失败");
            }
        }
    }

    private static boolean samePages(List<PageLinks> expected, List<PageLinks> actual) {
        if (expected.size() != actual.size()) {
            return false;
        }
        for (int index = 0; index < expected.size(); index++) {
            PageLinks before = expected.get(index);
            PageLinks after = actual.get(index);
            if (before.page != after.page || before.web != after.web || before.remote != after.remote) {
                return false;
            }
        }
        return true;
    }

    /** 只按链接注释主动作的名称识别，不读取或访问目标。@author WangYunL */
    private static String externalAction(PDAnnotation annotation) {
        if (!(annotation instanceof PDAnnotationLink)) {
            return "";
        }
        COSBase raw = annotation.getCOSObject().getDictionaryObject(COSName.A);
        String type = raw instanceof COSDictionary ? ((COSDictionary) raw).getNameAsString(COSName.S) : null;
        return "URI".equals(type) || "GoToR".equals(type) ? type : "";
    }

    /** 摘要对外只提供来源页与可取消的链接数。@author WangYunL */
    static final class PageLinks {
        public final int page;
        public int web;
        public int remote;

        private PageLinks(int page) {
            this.page = page;
        }
    }
}
