package com.onlyoffice.pdf.annotation;

import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** 聚合批注、回复和弹窗的关系，保证同一讨论成组处理。@author WangYunL */
final class PdfReviewAnnotationGroups {
    static final int MAX_PAGES = 1000;
    private static final int MAX_ANNOTATIONS = 10000;
    private static final Set<String> REVIEW = new HashSet<>(Arrays.asList(
        "Text", "FreeText", "Highlight", "Underline", "StrikeOut", "Squiggly", "Ink", "Square", "Circle", "Line", "Polygon", "PolyLine", "Stamp", "Caret"));
    private static final String POPUP_TYPE = "Popup";
    private static final COSName REPLY = COSName.getPDFName("IRT");
    private static final COSName POPUP = COSName.getPDFName("Popup");
    private static final COSName STRUCT_PARENT = COSName.getPDFName("StructParent");

    private PdfReviewAnnotationGroups() {
    }

    static List<Group> read(PDDocument pdf) throws IOException {
        if (pdf.getNumberOfPages() > MAX_PAGES) {
            throw tooLarge();
        }
        List<Item> all = new ArrayList<>();
        Map<COSDictionary, Item> byDictionary = new IdentityHashMap<>(16);
        int position = 0;
        for (PDPage page : pdf.getPages()) {
            position++;
            for (PDAnnotation annotation : page.getAnnotations()) {
                if (all.size() >= MAX_ANNOTATIONS) {
                    throw tooLarge();
                }
                Item item = new Item(position, annotation);
                Item previous = byDictionary.putIfAbsent(item.annotation, item);
                if (previous != null) {
                    item.link(previous);
                }
                all.add(item);
            }
        }
        for (Item item : all) {
            item.connect(item.annotation.getDictionaryObject(REPLY), byDictionary);
            item.connect(item.annotation.getDictionaryObject(POPUP), byDictionary);
            if (item.popup) {
                COSBase parent = item.annotation.getDictionaryObject(COSName.PARENT);
                if (parent == null) {
                    item.protectedItem = true;
                }
                item.connect(parent, byDictionary);
            }
        }
        List<Group> groups = new ArrayList<>();
        for (Item item : all) {
            if (!item.visited) {
                groups.add(collect(item));
            }
        }
        return groups;
    }

    private static Group collect(Item first) {
        Group group = new Group();
        Deque<Item> pending = new ArrayDeque<>();
        first.visited = true;
        pending.addLast(first);
        while (!pending.isEmpty()) {
            Item item = pending.removeFirst();
            group.items.add(item);
            group.pages.add(item.page);
            group.protectedGroup |= item.protectedItem;
            group.reviewGroup |= item.review;
            for (Item other : item.links) {
                if (!other.visited) {
                    other.visited = true;
                    pending.addLast(other);
                }
            }
        }
        return group;
    }

    private static ResponseStatusException tooLarge() {
        return new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "审阅批注清理支持最多 1000 页和 10000 项注释");
    }

    /** 关系连接的注释组，包含其实际所在的全部页面。@author WangYunL */
    static final class Group {
        final List<Item> items = new ArrayList<>();
        final Set<Integer> pages = new TreeSet<>();
        boolean protectedGroup;
        boolean reviewGroup;
    }

    /** 使用 PDF 对象身份匹配回复、父批注和弹窗。@author WangYunL */
    static final class Item {
        final int page;
        final COSDictionary annotation;
        final boolean review;
        final boolean popup;
        private final List<Item> links = new ArrayList<>();
        private boolean protectedItem;
        private boolean visited;

        private Item(int page, PDAnnotation value) {
            this.page = page;
            annotation = value.getCOSObject();
            review = REVIEW.contains(value.getSubtype());
            popup = POPUP_TYPE.equals(value.getSubtype());
            protectedItem = (!review && !popup) || annotation.containsKey(STRUCT_PARENT);
        }

        private void connect(COSBase reference, Map<COSDictionary, Item> items) {
            if (reference == null) {
                return;
            }
            Item related = items.get(reference);
            if (related == null) {
                protectedItem = true;
            } else {
                link(related);
            }
        }

        private void link(Item related) {
            if (related != this) {
                links.add(related);
                related.links.add(this);
            }
        }
    }
}
