package com.onlyoffice.pdf.copy;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.pdf.page.PdfPagePlan;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/** 对 PDF 副本按原页号选择处理范围，重复页仅处理一次。@author WangYunL */
public final class PdfCopyPageSelection {
    private static final String ALL_PAGES = "all";
    private final boolean allPages;
    private final Set<Integer> pages;

    private PdfCopyPageSelection(String range) {
        allPages = ALL_PAGES.equals(range);
        pages = allPages ? Collections.emptySet() : new LinkedHashSet<>(PdfPagePlan.parsePages(range, PdfPagePlan.MAX_PAGES));
    }

    public static PdfCopyPageSelection read(JsonNode pages) {
        if (!pages.isTextual()) {
            throw PdfPagePlan.invalid("请选择要处理的 PDF 页码");
        }
        return new PdfCopyPageSelection(pages.textValue());
    }

    /** 分享水印始终覆盖成品所有页面。@author WangYunL */
    public static PdfCopyPageSelection all() {
        return new PdfCopyPageSelection(ALL_PAGES);
    }

    public void requireWithin(int count) {
        if (count < 1) {
            throw PdfPagePlan.invalid("PDF 没有可处理的页面");
        }
        if (pages.stream().anyMatch(page -> page > count)) {
            throw PdfPagePlan.invalid("页码超出当前 PDF 的 " + count + " 页");
        }
    }

    public boolean includes(int page) {
        return allPages || pages.contains(page);
    }
}
