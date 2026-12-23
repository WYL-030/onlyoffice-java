package com.onlyoffice.pdf.layout;

/** 将有序源页映射到输出面，册子按纸张从外到内交替输出正反面。@author WangYunL */
final class PdfNupPageOrder {
    private static final int FACES_PER_PAPER = 2;
    private static final int PAGES_PER_BOOKLET_PAPER = 4;
    private final PdfNupRequest request;
    private final int total;
    private final int facesPerSignature;
    final int cells;
    final int faces;

    PdfNupPageOrder(PdfNupRequest request, int sourcePageCount) {
        this.request = request;
        total = request.pages.isEmpty() ? sourcePageCount : request.pages.size();
        cells = request.rows * request.columns;
        faces = request.booklet ? ((total - 1) / PAGES_PER_BOOKLET_PAPER + 1) * FACES_PER_PAPER
            : (total - 1) / cells + 1;
        facesPerSignature = request.signatureSheets == 0 ? faces : request.signatureSheets * FACES_PER_PAPER;
    }

    /** 返回指定格位的源页号，补白格位返回零。@author WangYunL */
    int sourcePage(int face, int cell) {
        long index = request.booklet ? bookletIndex(face, cell) : (long) face * cells + cell;
        if (index >= total) {
            return 0;
        }
        int ordinal = (int) index;
        return request.pages.isEmpty() ? ordinal + 1 : request.pages.get(ordinal);
    }

    private long bookletIndex(int face, int cell) {
        int first = signatureStartFace(face);
        int within = face - first;
        int length = Math.min(facesPerSignature, faces - first);
        int firstHalfCell = within % FACES_PER_PAPER;
        if (!request.rightBinding) {
            firstHalfCell = cells - 1 - firstHalfCell;
        }
        // 每帖有独立的首尾页，最后一帖按本帖的实际纸张数补白。@author WangYunL
        long start = (long) first * cells;
        return start + (cell == firstHalfCell ? within : (long) length * cells - 1 - within);
    }

    int signatureStartFace(int face) {
        return face / facesPerSignature * facesPerSignature;
    }

    int signatureNumber(int face) {
        return face / facesPerSignature + 1;
    }

    int signatureFirstSheet(int face) {
        return signatureStartFace(face) / FACES_PER_PAPER + 1;
    }

    int signatureLastSheet(int face) {
        return Math.min(faces, signatureStartFace(face) + facesPerSignature) / FACES_PER_PAPER;
    }

    boolean hasMultipleSignatures() {
        return faces > facesPerSignature;
    }
}
