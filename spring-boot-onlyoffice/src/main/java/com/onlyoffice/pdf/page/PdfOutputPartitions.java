package com.onlyoffice.pdf.page;

import com.fasterxml.jackson.databind.JsonNode;

import org.apache.pdfbox.pdmodel.common.PDRectangle;

import java.util.ArrayList;
import java.util.List;

/** 以已有来源组或连续成品页序定义拆分包的分界。@author WangYunL */
final class PdfOutputPartitions {
    private static final int MIN_PARTS = 2;

    private PdfOutputPartitions() {
    }

    static List<Part> read(JsonNode request, List<PdfPagePlan.Group> groups, int total) {
        JsonNode sizeNode = request.path("pagesPerPart");
        if (sizeNode.isMissingNode()) {
            return byGroup(groups);
        }
        if (!sizeNode.isIntegralNumber() || !sizeNode.canConvertToInt()
            || sizeNode.asInt() < 1 || sizeNode.asInt() >= total) {
            throw PdfPagePlan.invalid("每份页数须为小于成品总页数的正整数");
        }
        int size = sizeNode.asInt();
        int number = (total + size - 1) / size;
        if (number > PdfPagePlan.MAX_GROUPS) {
            throw PdfPagePlan.invalid("拆分最多输出 " + PdfPagePlan.MAX_GROUPS + " 份 PDF，请增加每份页数");
        }
        return byPageCount(groups, size, total, number);
    }

    private static List<Part> byGroup(List<PdfPagePlan.Group> groups) {
        if (groups.size() < MIN_PARTS) {
            throw PdfPagePlan.invalid("拆分至少需要 2 个页面组");
        }
        List<Part> result = new ArrayList<>(groups.size());
        int offset = 0;
        for (int index = 0; index < groups.size(); index++) {
            PdfPagePlan.Group group = groups.get(index);
            String name = group.blank != null && group.title.trim().isEmpty() ? "空白页" : group.title;
            Part part = new Part(offset, name);
            part.add(index, group);
            result.add(part);
            offset += group.count();
        }
        return result;
    }

    private static List<Part> byPageCount(List<PdfPagePlan.Group> groups, int size, int total, int number) {
        List<Part> result = new ArrayList<>(number);
        int groupIndex = 0;
        int from = 0;
        for (int start = 0; start < total; start += size) {
            int end = Math.min(start + size, total);
            Part part = new Part(start, "成品第" + (start + 1) + "-" + end + "页");
            int remaining = end - start;
            while (remaining > 0) {
                PdfPagePlan.Group group = groups.get(groupIndex);
                int count = Math.min(remaining, group.count() - from);
                part.add(groupIndex, group.slice(from, from + count));
                from += count;
                remaining -= count;
                if (from == group.count()) {
                    groupIndex++;
                    from = 0;
                }
            }
            result.add(part);
        }
        return result;
    }

    /** 通过原始组索引关联切分前已解析的空白页纸张。@author WangYunL */
    static final class Part {
        final int offset;
        final String title;
        final List<PdfPagePlan.Group> groups = new ArrayList<>();
        private final List<Integer> originalGroups = new ArrayList<>();

        Part(int offset, String title) {
            this.offset = offset;
            this.title = title;
        }

        private void add(int groupIndex, PdfPagePlan.Group slice) {
            originalGroups.add(groupIndex);
            groups.add(slice);
        }

        List<PDRectangle> sizes(List<PDRectangle> original) {
            List<PDRectangle> sizes = new ArrayList<>(originalGroups.size());
            for (Integer index : originalGroups) {
                sizes.add(original.get(index));
            }
            return sizes;
        }
    }
}
