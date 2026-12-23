package com.onlyoffice.pdf.navigation;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.PDPageLabelRange;
import org.apache.pdfbox.pdmodel.common.PDPageLabels;

import java.io.IOException;
import java.util.List;
import java.util.NavigableSet;

/** 根据提取顺序重建页码标签，保留原编号样式和前缀。@author WangYunL */
public final class PdfExtractPageLabels {
    private PdfExtractPageLabels() {
    }

    public static void apply(PDDocument source, PDDocument target, List<Integer> pages) throws IOException {
        PDPageLabels original = source.getDocumentCatalog().getPageLabels();
        if (original == null) {
            return;
        }
        PDPageLabels labels = new PDPageLabels(target);
        NavigableSet<Integer> starts = original.getPageIndices();
        int previous = -2;
        for (int output = 0; output < pages.size(); output++) {
            int index = pages.get(output) - 1;
            int start = starts.floor(index);
            // 源页连续且未跨入新编号区段时，成品继续使用前一个区段。@author WangYunL
            if (index != previous + 1 || index == start) {
                labels.setLabelItem(output, item(original.getPageLabelRange(start), index, start));
            }
            previous = index;
        }
        target.getDocumentCatalog().setPageLabels(labels);
    }

    /** 只复制页标签的显示属性，重新计算该源页在原编号区段中的起始编号。@author WangYunL */
    private static PDPageLabelRange item(PDPageLabelRange source, int index, int start) {
        PDPageLabelRange target = new PDPageLabelRange();
        String prefix = source.getPrefix();
        if (prefix != null) {
            target.setPrefix(prefix);
        }
        String style = source.getStyle();
        if (style != null) {
            long number = (long) Math.max(1, source.getStart()) + index - start;
            if (number > Integer.MAX_VALUE) {
                target.setStyle(PDPageLabelRange.STYLE_DECIMAL);
                target.setStart(index + 1);
            } else {
                target.setStyle(style);
                target.setStart((int) number);
            }
        }
        return target;
    }
}
