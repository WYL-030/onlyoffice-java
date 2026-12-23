package com.onlyoffice.pdf.page;

import com.onlyoffice.pdf.navigation.PdfExtractBookmarks;
import com.onlyoffice.pdf.navigation.PdfExtractPageLabels;

import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 文件库提取和临时快照提取共用页面与导航的复制方式。@author WangYunL */
public final class PdfPageSelectionWriter {
    private PdfPageSelectionWriter() {
    }

    static void write(PDDocument source, Path output, List<Integer> pages, boolean navigation, boolean pageLabels)
        throws IOException {
        write(source, output, pages, navigation, pageLabels, PdfExtractBookmarks.EMPTY);
    }

    /** 个人书签只写入成品，和原有目录导航及页码标签独立。@author WangYunL */
    static void write(PDDocument source, Path output, List<Integer> pages, boolean navigation, boolean pageLabels,
                      PdfExtractBookmarks bookmarks) throws IOException {
        try (PDDocument target = new PDDocument(IOUtils.createTempFileOnlyStreamCache())) {
            copyInto(source, target, pages, navigation, pageLabels);
            bookmarks.apply(target, pages);
            target.save(output.toFile());
        }
    }

    /** 导出与分享均可向独立文档复制页面及内部导航，目录级资源留在原件。@author WangYunL */
    public static void copyInto(PDDocument source, PDDocument target, List<Integer> pages, boolean navigation, boolean pageLabels)
        throws IOException {
        int count = PdfPageContent.requirePageCount(source);
        if (pages.stream().anyMatch(page -> page > count)) {
            throw PdfPagePlan.invalid("页码超出当前 PDF 的 " + count + " 页");
        }
        target.setVersion(Math.max(target.getVersion(), source.getVersion()));
        PdfPageContent copier = new PdfPageContent(target);
        List<PDPage> ordered = new ArrayList<>(pages.size());
        for (int page : pages) {
            PDPage copy = copier.copy(source.getPage(page - 1), page, 0);
            ordered.add(copy);
            target.addPage(copy);
        }
        if (navigation) {
            retainNavigation(source, target, pages, ordered);
        }
        if (pageLabels) {
            PdfExtractPageLabels.apply(source, target, pages);
        }
    }

    /** 重建指向成品页的内部链接和书签，重复页使用第一次出现的位置作为普通目标。@author WangYunL */
    private static void retainNavigation(PDDocument source, PDDocument target, List<Integer> pages, List<PDPage> ordered)
        throws IOException {
        Map<Integer, PDPage> first = new LinkedHashMap<>(pages.size());
        for (int index = 0; index < pages.size(); index++) {
            first.putIfAbsent(pages.get(index), ordered.get(index));
        }
        PdfNavigationTargets destinations = new PdfNavigationTargets(source);
        new PdfNavigationLinks(source, destinations).copyGroup(pages, ordered, first, Collections.emptyMap());
        PDDocumentOutline outline = new PDDocumentOutline();
        PdfNavigationOutlines.attach(outline, new PdfNavigationOutlines(destinations).read(source),
            first, null, Collections.emptyMap());
        if (outline.hasChildren()) {
            target.getDocumentCatalog().setDocumentOutline(outline);
        }
    }
}
