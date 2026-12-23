package com.onlyoffice.pdf.page;

import java.util.BitSet;
import java.util.List;

/** 计算正文实际页位置和原清单页位置，按打印目录后的物理奇偶补齐双面边界。@author WangYunL */
final class PdfAssemblyPlacement {
    private final int[] physicalStarts;
    private final int[] sequenceStarts;
    private final BitSet automatic = new BitSet();
    private final BitSet manual = new BitSet();
    final int sequencePages;

    PdfAssemblyPlacement(List<PdfPagePlan.Group> groups, int directoryPages, boolean duplexFront) {
        physicalStarts = new int[groups.size()];
        sequenceStarts = new int[groups.size()];
        int body = 0;
        int sequence = 0;
        for (int index = 0; index < groups.size(); index++) {
            PdfPagePlan.Group group = groups.get(index);
            if (duplexFront && group.blank == null && backSide(directoryPages + body)) {
                automatic.set(body);
                body++;
            }
            physicalStarts[index] = body;
            sequenceStarts[index] = sequence;
            if (group.blank != null) {
                manual.set(body, body + group.count());
            }
            body += group.count();
            sequence += group.count();
        }
        verifyLimit(body);
        sequencePages = sequence;
    }

    private PdfAssemblyPlacement(int directoryPages, int selectedPages) {
        int padded = backSide(directoryPages) ? 1 : 0;
        if (padded != 0) {
            automatic.set(0);
        }
        physicalStarts = new int[]{padded, padded + 1};
        sequenceStarts = new int[]{0, 1};
        sequencePages = selectedPages;
        verifyLimit(selectedPages + padded);
    }

    /** 正反面交错保留两个来源的首处，奇数页目录之后补足目录的背面。@author WangYunL */
    static PdfAssemblyPlacement interleave(int directoryPages, int selectedPages) {
        return new PdfAssemblyPlacement(directoryPages, selectedPages);
    }

    private static void verifyLimit(int body) {
        if (body > PdfPagePlan.MAX_PAGES) {
            throw PdfPagePlan.invalid("含双面补页的正文最多包含 " + PdfPagePlan.MAX_PAGES + " 页");
        }
    }

    private static boolean backSide(int pagesBefore) {
        return pagesBefore % 2 != 0;
    }

    int physicalStart(int group) {
        return physicalStarts[group];
    }

    int sequenceStart(int group) {
        return sequenceStarts[group];
    }

    boolean paddingBefore(int group) {
        int preceding = physicalStarts[group] - 1;
        return preceding >= 0 && automatic.get(preceding);
    }

    boolean padding(int bodyIndex) {
        return automatic.get(bodyIndex);
    }

    boolean blank(int bodyIndex) {
        return manual.get(bodyIndex) || automatic.get(bodyIndex);
    }
}
