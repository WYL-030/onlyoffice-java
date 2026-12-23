package com.onlyoffice.pdf.page;

import com.fasterxml.jackson.databind.JsonNode;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 从正反两组扫描页生成交替的实际输出顺序。@author WangYunL */
final class PdfScanInterleave {
    private static final String SETTING = "interleave";
    private static final int SIDES = 2;
    private static final int FRONT = 0;
    private static final int BACK = 1;
    private final boolean reverseBack;
    private final boolean appendRemaining;
    final List<PdfPagePlan.Group> groups;
    private final List<PageSlot> order;

    private PdfScanInterleave(List<PdfPagePlan.Group> selected, boolean reverseBack, boolean appendRemaining) {
        this.reverseBack = reverseBack;
        this.appendRemaining = appendRemaining;
        PdfPagePlan.Group front = selected.get(FRONT);
        PdfPagePlan.Group back = selected.get(BACK);
        if (reverseBack) {
            List<Integer> reversed = new ArrayList<>(back.pages);
            Collections.reverse(reversed);
            back = new PdfPagePlan.Group(back.id, back.revision, reversed, back.rotation, back.title);
        }
        groups = Arrays.asList(front, back);
        order = order(front.count(), back.count());
    }

    static boolean requested(JsonNode request) {
        return request.hasNonNull(SETTING);
    }

    static PdfScanInterleave read(JsonNode request, List<PdfPagePlan.Group> groups) {
        if (!requested(request)) {
            return null;
        }
        JsonNode options = request.path(SETTING);
        if (!options.isObject()) {
            throw PdfPagePlan.invalid("正反面交错设置须为对象");
        }
        if (groups.size() != SIDES || groups.stream().anyMatch(group -> group.blank != null)) {
            throw PdfPagePlan.invalid("正反面交错需要两个 PDF 来源组，先正面后反面");
        }
        boolean reverse = flag(options, "reverseBack");
        boolean append = flag(options, "appendRemaining");
        int gap = groups.get(FRONT).count() - groups.get(BACK).count();
        boolean mismatched = gap < 0 || gap > 1;
        if (!append && mismatched) {
            throw PdfPagePlan.invalid("正反面页数应相同，或正面仅多一页；也可选择将剩余页追加到末尾");
        }
        return new PdfScanInterleave(groups, reverse, append);
    }

    private static boolean flag(JsonNode options, String name) {
        JsonNode value = options.path(name);
        if (!value.isMissingNode() && !value.isBoolean()) {
            throw PdfPagePlan.invalid("正反面交错选项须为布尔值");
        }
        return value.asBoolean(false);
    }

    private static List<PageSlot> order(int front, int back) {
        List<PageSlot> result = new ArrayList<>(front + back);
        int positions = Math.max(front, back);
        for (int index = 0; index < positions; index++) {
            if (index < front) {
                result.add(new PageSlot(FRONT, index));
            }
            if (index < back) {
                result.add(new PageSlot(BACK, index));
            }
        }
        return result;
    }

    PdfAssemblyPlacement placement(int directoryPages) {
        return PdfAssemblyPlacement.interleave(directoryPages, order.size());
    }

    void assemble(PDDocument target, List<List<PDPage>> output, PdfAssemblyPlacement placement, PdfPrintedContents.Prepared directory) {
        if (placement.paddingBefore(FRONT)) {
            target.addPage(directory.blankBackingPage());
        }
        for (PageSlot slot : order) {
            target.addPage(output.get(slot.side).get(slot.index));
        }
    }

    /** 同一来源出现在两组时，书签优先定位到交错结果中该源页的首次出现位置。@author WangYunL */
    Map<Integer, PDPage> firstCopies(List<List<PDPage>> output) {
        Map<Integer, PDPage> copies = new LinkedHashMap<>(order.size());
        for (PageSlot slot : order) {
            int sourcePage = groups.get(slot.side).pages.get(slot.index);
            copies.putIfAbsent(sourcePage, output.get(slot.side).get(slot.index));
        }
        return copies;
    }

    void appendIdentity(StringBuilder identity) {
        identity.append("\nscan-interleave/").append(reverseBack).append('/').append(appendRemaining);
    }

    /** 交错后的每一项保留来源组和该组已选位置。@author WangYunL */
    private static final class PageSlot {
        final int side;
        final int index;

        PageSlot(int side, int index) {
            this.side = side;
            this.index = index;
        }
    }
}
