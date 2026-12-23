package com.onlyoffice.pdf.page;

import com.onlyoffice.document.storage.LocalDocumentStore;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** 在合并成品上组织页面组书签，可与既有原文导航同时使用。@author WangYunL */
final class PdfAssemblyOutline {
    private static final Pattern INVISIBLE = Pattern.compile("[\\p{Cc}\\p{Cf}]");
    private static final Pattern PDF_SUFFIX = Pattern.compile("(?i)\\.pdf$");
    private final List<String> groupTitles;
    private final boolean groupBookmarks;
    private final boolean printedContents;
    private final PDDocumentOutline root = new PDDocumentOutline();
    private final PDOutlineItem originalsFolder;
    private final PDOutlineNode originals;

    PdfAssemblyOutline(boolean preserveNavigation, List<String> groupTitles, boolean groupBookmarks, boolean printedContents) {
        this.groupTitles = groupTitles;
        this.groupBookmarks = groupBookmarks;
        this.printedContents = printedContents;
        originalsFolder = preserveNavigation && groupBookmarks ? new PDOutlineItem() : null;
        originals = preserveNavigation ? (originalsFolder == null ? root : originalsFolder) : null;
    }

    /** 自定义标题为空时取授权来源的文件名，统一去除不可见字符。@author WangYunL */
    static List<String> titles(List<PdfPagePlan.Group> groups, List<LocalDocumentStore.Document> sources) {
        Map<String, String> names = new HashMap<>(sources.size());
        for (LocalDocumentStore.Document source : sources) {
            names.put(source.getId(), PDF_SUFFIX.matcher(source.getName()).replaceFirst(""));
        }
        List<String> result = new ArrayList<>(groups.size());
        for (PdfPagePlan.Group group : groups) {
            String value = plain(group.title);
            if (value.isEmpty() && group.blank != null) {
                result.add("");
            } else {
                result.add(PdfNavigationOutlines.title(value.isEmpty() ? plain(names.get(group.id)) : value));
            }
        }
        return result;
    }

    private static String plain(String value) {
        String utf8 = new String(value.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);
        return INVISIBLE.matcher(utf8).replaceAll(" ").trim();
    }

    /** 原文目录可独立收集，对应的文档内链接沿用原有复制逻辑。@author WangYunL */
    PDOutlineNode originals() {
        return originals;
    }

    /** 正文书签和可打印目录独立开启，共用同一组标题。@author WangYunL */
    List<String> printTitles() {
        return printedContents ? groupTitles : Collections.emptyList();
    }

    /** 只在启用页面组目录时加入标题，兼容既有合并操作的结果标识。@author WangYunL */
    void appendIdentity(StringBuilder identity) {
        if (originals != null) {
            identity.append("\nkeep-navigation");
        }
        if (groupBookmarks) {
            identity.append("\npage-group-bookmarks");
        }
        if (printedContents) {
            identity.append("\nprinted-contents");
        }
        if (groupBookmarks || printedContents) {
            for (String title : groupTitles) {
                identity.append('\n').append(title.length()).append(':').append(title);
            }
        }
    }

    /** 每组以所选第一张实际输出页为目标，同一源页重复出现时也能分别定位。@author WangYunL */
    void publish(PDDocument target, List<List<PDPage>> output) throws IOException {
        if (groupBookmarks) {
            for (int index = 0; index < groupTitles.size(); index++) {
                if (groupTitles.get(index).isEmpty()) {
                    continue;
                }
                PDOutlineItem item = new PDOutlineItem();
                item.setTitle(String.format(Locale.ROOT, "%02d. %s", index + 1, groupTitles.get(index)));
                item.setDestination(PdfNavigationOutlines.fitPage(output.get(index).get(0)));
                root.addLast(item);
            }
        }
        if (originalsFolder != null && originalsFolder.hasChildren()) {
            originalsFolder.setTitle("原文目录");
            originalsFolder.setDestination(originalsFolder.getFirstChild().getDestination());
            root.addLast(originalsFolder);
        }
        if (root.hasChildren()) {
            target.getDocumentCatalog().setDocumentOutline(root);
            root.openNode();
        }
    }
}
