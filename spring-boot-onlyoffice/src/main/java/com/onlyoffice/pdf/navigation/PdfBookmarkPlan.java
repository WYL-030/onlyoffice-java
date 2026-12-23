package com.onlyoffice.pdf.navigation;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.pdf.copy.PdfCopyService;
import com.onlyoffice.pdf.page.PdfPagePlan;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** 校验 PDF 书签制作的标题、层级、目标页及来源版本。@author WangYunL */
final class PdfBookmarkPlan {
    static final int MAX_BOOKMARKS = 160;
    static final int MAX_LEVEL = 4;
    static final int MAX_TITLE_LENGTH = 120;
    private static final String REPLACE = "replace";
    private static final String APPEND = "append";
    final Instant updatedAt;
    final boolean replace;
    final boolean openPanel;
    final List<Entry> entries;

    private PdfBookmarkPlan(Instant updatedAt, boolean replace, boolean openPanel, List<Entry> entries) {
        this.updatedAt = updatedAt;
        this.replace = replace;
        this.openPanel = openPanel;
        this.entries = entries;
    }

    static PdfBookmarkPlan read(JsonNode body) {
        Instant updatedAt = PdfCopyService.sourceVersion(body.path("sourceUpdatedAt").asText());
        String mode = body.path("mode").asText(APPEND);
        if (!APPEND.equals(mode) && !REPLACE.equals(mode)) {
            throw PdfPagePlan.invalid("请选择追加或替换 PDF 书签");
        }
        JsonNode panel = body.path("openPanel");
        if (!panel.isMissingNode() && !panel.isBoolean()) {
            throw PdfPagePlan.invalid("展开书签栏须为布尔值");
        }
        return new PdfBookmarkPlan(updatedAt, REPLACE.equals(mode), panel.asBoolean(false), readEntries(body.path("bookmarks")));
    }

    /** 整份书签副本与选页附件共用书签标题、页码及层级校验。@author WangYunL */
    static List<Entry> readEntries(JsonNode bookmarks) {
        if (!bookmarks.isArray() || bookmarks.isEmpty() || bookmarks.size() > MAX_BOOKMARKS) {
            throw PdfPagePlan.invalid("请输入 1 至 160 条 PDF 书签");
        }
        List<Entry> entries = new ArrayList<>(bookmarks.size());
        int previous = 0;
        for (JsonNode bookmark : bookmarks) {
            Entry entry = readEntry(bookmark, previous);
            previous = entry.level;
            entries.add(entry);
        }
        return entries;
    }

    private static Entry readEntry(JsonNode bookmark, int previous) {
        String title = bookmark.path("title").isTextual() ? bookmark.path("title").textValue().trim() : "";
        if (title.isEmpty() || title.length() > MAX_TITLE_LENGTH || title.codePoints().anyMatch(Character::isISOControl)) {
            throw PdfPagePlan.invalid("书签标题须为 1 至 120 字符，不含控制字符");
        }
        int page = number(bookmark.path("page"));
        int level = number(bookmark.path("level"));
        if (page < 1) {
            throw PdfPagePlan.invalid("书签页码须为正整数");
        }
        if (level < 1 || level > MAX_LEVEL || level > previous + 1) {
            throw PdfPagePlan.invalid("首条书签须为一级，后续最多四级，且不能跳过父级");
        }
        return new Entry(title, page, level);
    }

    private static int number(JsonNode value) {
        return value.isIntegralNumber() && value.canConvertToInt() ? value.intValue() : 0;
    }

    /** 生成书签使用物理页码，展示标题不作为 PDF 动作。@author WangYunL */
    static final class Entry {
        final String title;
        final int page;
        final int level;

        Entry(String title, int page, int level) {
            this.title = title;
            this.page = page;
            this.level = level;
        }
    }
}
