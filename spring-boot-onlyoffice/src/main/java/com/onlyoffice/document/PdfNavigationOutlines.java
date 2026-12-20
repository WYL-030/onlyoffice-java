package com.onlyoffice.document;

import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineNode;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 读取书签层级和章节页码，在结果中仅保留仍能定位到输出页的书签。@author WangYunL */
final class PdfNavigationOutlines {
    private static final int MAX_BOOKMARKS = 1024;
    private static final int MAX_DEPTH = 32;
    private static final int MAX_TITLE_LENGTH = 160;
    private final PdfNavigationTargets destinations;
    private final Set<COSDictionary> seen = Collections.newSetFromMap(new IdentityHashMap<>());

    PdfNavigationOutlines(PdfNavigationTargets destinations) {
        this.destinations = destinations;
    }

    List<Node> read(PDDocument pdf) throws IOException {
        PDDocumentOutline outline = pdf.getDocumentCatalog().getDocumentOutline();
        return outline == null ? Collections.emptyList() : children(outline.getFirstChild(), 0);
    }

    private List<Node> children(PDOutlineItem child, int depth) throws IOException {
        List<Node> nodes = new ArrayList<>();
        for (PDOutlineItem item = child; item != null; item = item.getNextSibling()) {
            if (!seen.add(item.getCOSObject())) {
                break;
            }
            if (depth >= MAX_DEPTH || seen.size() > MAX_BOOKMARKS) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "源 PDF 的书签层级或数量过多，可关闭保留目录后整理");
            }
            PdfNavigationTargets.Target target = resolve(item);
            nodes.add(new Node(title(item.getTitle()), target, item.isBold(), item.isItalic(), item.isNodeOpen(),
                children(item.getFirstChild(), depth + 1)));
        }
        return nodes;
    }

    private PdfNavigationTargets.Target resolve(PDOutlineItem item) {
        try {
            return destinations.resolve(item.getDestination(), item.getAction());
        } catch (IOException ignored) {
            // 单个损坏的目标只影响对应书签，仍然读取它的有效子书签。@author WangYunL
            return null;
        }
    }

    static String title(String original) {
        String value = original == null ? "" : original.replaceAll("\\p{Cntrl}", " ").trim();
        if (value.codePointCount(0, value.length()) > MAX_TITLE_LENGTH) {
            value = value.substring(0, value.offsetByCodePoints(0, MAX_TITLE_LENGTH));
        }
        return value.isEmpty() ? "未命名书签" : value;
    }

    /** 以同级或上级的下一处较大页码作为章节结束边界。@author WangYunL */
    static List<Chapter> chapters(List<Node> nodes, int pages) {
        List<Chapter> flattened = new ArrayList<>();
        flatten(nodes, flattened, 0);
        for (int i = 0; i < flattened.size(); i++) {
            Chapter item = flattened.get(i);
            item.last = pages;
            for (int j = i + 1; j < flattened.size(); j++) {
                Chapter next = flattened.get(j);
                if (next.depth <= item.depth && next.first > item.first) {
                    item.last = next.first - 1;
                    break;
                }
            }
        }
        return flattened;
    }

    private static void flatten(List<Node> nodes, List<Chapter> outline, int level) {
        for (Node node : nodes) {
            int page = start(node);
            if (page > 0) {
                outline.add(new Chapter(node.title, level, page));
            }
            flatten(node.children, outline, level + 1);
        }
    }

    private static int start(Node node) {
        if (node.target != null) {
            return node.target.number;
        }
        for (Node child : node.children) {
            int start = start(child);
            if (start > 0) {
                return start;
            }
        }
        return 0;
    }

    /** 分组标题定位到实际保留的第一页，单一来源则保留原目录层次。@author WangYunL */
    static void attach(PDOutlineNode outline, List<Node> nodes, Map<Integer, PDPage> pages, String section,
                       Map<PDPage, PdfPaperPlacement> locations) throws IOException {
        PDOutlineItem group = new PDOutlineItem();
        for (Node node : nodes) {
            PDOutlineItem item = copy(node, pages, locations);
            if (item != null) {
                if (section == null) {
                    outline.addLast(item);
                } else {
                    group.addLast(item);
                }
            }
        }
        if (group.hasChildren()) {
            group.setTitle(section);
            group.setDestination(fitPage(pages.values().iterator().next()));
            outline.addLast(group);
            group.openNode();
        }
    }

    /** 输出目录使用目标 PDF 中的页对象，避免把来源页号当作成品页号。@author WangYunL */
    static PDPageFitDestination fitPage(PDPage page) {
        PDPageFitDestination destination = new PDPageFitDestination();
        destination.setPage(page);
        return destination;
    }

    private static PDOutlineItem copy(Node node, Map<Integer, PDPage> pages, Map<PDPage, PdfPaperPlacement> locations) throws IOException {
        PDOutlineItem item = new PDOutlineItem();
        for (Node child : node.children) {
            PDOutlineItem nested = copy(child, pages, locations);
            if (nested != null) {
                item.addLast(nested);
            }
        }
        PDPage destination = node.target == null ? null : pages.get(node.target.number);
        if (destination != null) {
            item.setDestination(node.target.on(destination, locations.get(destination)));
        } else if (item.hasChildren()) {
            item.setDestination(item.getFirstChild().getDestination());
        } else {
            return null;
        }
        item.setTitle(node.title);
        item.setBold(node.bold);
        item.setItalic(node.italic);
        if (node.open && item.hasChildren()) {
            item.openNode();
        }
        return item;
    }

    /** 内部使用的目录树节点，目标只有原始页号和阅读位置。@author WangYunL */
    static final class Node {
        final String title;
        final PdfNavigationTargets.Target target;
        final boolean bold;
        final boolean italic;
        final boolean open;
        final List<Node> children;

        Node(String title, PdfNavigationTargets.Target target, boolean bold, boolean italic, boolean open, List<Node> children) {
            this.title = title;
            this.target = target;
            this.bold = bold;
            this.italic = italic;
            this.open = open;
            this.children = children;
        }
    }

    /** 返回给页面整理器的章节位置。@author WangYunL */
    static final class Chapter {
        public final String title;
        public final int depth;
        public final int first;
        public int last;

        Chapter(String title, int depth, int first) {
            this.title = title;
            this.depth = depth;
            this.first = first;
        }
    }
}
