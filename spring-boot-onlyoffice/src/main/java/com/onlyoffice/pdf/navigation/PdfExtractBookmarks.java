package com.onlyoffice.pdf.navigation;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.pdf.page.PdfPagePlan;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 把选中的个人书签映射到提取稿，沿成品顺序挂到独立目录组下。@author WangYunL */
public final class PdfExtractBookmarks {
    public static final PdfExtractBookmarks EMPTY = new PdfExtractBookmarks(Collections.emptyMap());
    private final Map<Integer, String> titles;

    private PdfExtractBookmarks(Map<Integer, String> titles) {
        this.titles = titles;
    }

    public static PdfExtractBookmarks read(JsonNode input, List<Integer> pages) {
        if (input.isMissingNode()) {
            return EMPTY;
        }
        List<PdfBookmarkPlan.Entry> entries = PdfBookmarkPlan.readEntries(input);
        Set<Integer> selected = new HashSet<>(pages);
        Map<Integer, String> titles = new HashMap<>(entries.size());
        for (PdfBookmarkPlan.Entry entry : entries) {
            if (entry.level != 1 || !selected.contains(entry.page) || titles.putIfAbsent(entry.page, entry.title) != null) {
                throw PdfPagePlan.invalid("个人书签须对应已提取的页码，每页只能包含一个一级书签");
            }
        }
        return new PdfExtractBookmarks(titles);
    }

    public void apply(PDDocument target, List<Integer> pages) {
        if (titles.isEmpty()) {
            return;
        }
        PDDocumentOutline outline = target.getDocumentCatalog().getDocumentOutline();
        if (outline == null) {
            outline = new PDDocumentOutline();
            target.getDocumentCatalog().setDocumentOutline(outline);
        }
        PDOutlineItem group = new PDOutlineItem();
        group.setTitle("个人页书签");
        Set<Integer> added = new HashSet<>(titles.size());
        for (int index = 0; index < pages.size(); index++) {
            int sourcePage = pages.get(index);
            String title = titles.get(sourcePage);
            if (title != null && added.add(sourcePage)) {
                PDOutlineItem item = new PDOutlineItem();
                item.setTitle(title);
                item.setDestination(target.getPage(index));
                group.addLast(item);
                if (added.size() == 1) {
                    group.setDestination(target.getPage(index));
                }
            }
        }
        outline.addLast(group);
        group.openNode();
        outline.openNode();
    }
}
