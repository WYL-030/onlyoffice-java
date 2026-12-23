package com.onlyoffice.pdf.page;

import com.fasterxml.jackson.databind.JsonNode;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 解析用户插入的空白页，并从同一批源快照读取指定相邻页的实际纸张。@author WangYunL */
final class PdfBlankPages {
    private static final int HALF_TURN = 180;
    private static final String PAPER = "paper";
    private static final String COUNT = "count";
    private static final String LANDSCAPE = "landscape";
    final int count;
    private final Paper paper;
    private final boolean landscape;

    private PdfBlankPages(int count, Paper paper, boolean landscape) {
        this.count = count;
        this.paper = paper;
        this.landscape = landscape;
    }

    /** 成品分块仅调整空白组的页数，继续使用原始纸张设定。@author WangYunL */
    PdfBlankPages withCount(int count) {
        return new PdfBlankPages(count, paper, landscape);
    }

    static PdfBlankPages read(JsonNode request) {
        if (!request.isObject()) {
            throw PdfPagePlan.invalid("空白页设置须为对象");
        }
        JsonNode count = request.path(COUNT);
        if (!count.isIntegralNumber() || !count.canConvertToInt() || count.intValue() < 1) {
            throw PdfPagePlan.invalid("空白页数量须为正整数");
        }
        Paper paper = Paper.read(request.path(PAPER).asText());
        JsonNode orientation = request.path(LANDSCAPE);
        if (!orientation.isMissingNode() && !orientation.isBoolean()) {
            throw PdfPagePlan.invalid("空白页横向选项须为布尔值");
        }
        if (paper.direction != 0 && orientation.asBoolean()) {
            throw PdfPagePlan.invalid("跟随相邻来源页时使用来源页的纸张方向");
        }
        return new PdfBlankPages(count.intValue(), paper, orientation.asBoolean());
    }

    /** 先解析全部纸张，拆分为独立 PDF 后仍使用原顺序中的相邻来源页。@author WangYunL */
    static List<PDRectangle> sizes(List<PdfPagePlan.Group> groups, PdfPageSnapshots sources) throws IOException {
        List<PDRectangle> output = new ArrayList<>(Collections.nCopies(groups.size(), null));
        Map<String, List<BorrowedPaper>> reads = new LinkedHashMap<>();
        for (int index = 0; index < groups.size(); index++) {
            PdfBlankPages blank = groups.get(index).blank;
            if (blank == null) {
                continue;
            }
            if (blank.paper.direction == 0) {
                PDRectangle size = blank.paper.standard;
                output.set(index, oriented(size.getWidth(), size.getHeight(), blank.landscape));
            } else {
                BorrowedPaper reference = reference(groups, index, blank.paper.direction);
                reads.computeIfAbsent(reference.group.id, key -> new ArrayList<>()).add(reference);
            }
        }
        for (Map.Entry<String, List<BorrowedPaper>> entry : reads.entrySet()) {
            readSizes(sources.get(entry.getKey()), entry.getValue(), output);
        }
        return output;
    }

    private static BorrowedPaper reference(List<PdfPagePlan.Group> groups, int slot, int direction) {
        for (int index = slot + direction; index >= 0 && index < groups.size(); index += direction) {
            PdfPagePlan.Group group = groups.get(index);
            if (group.blank == null) {
                int selected = direction < 0 ? group.pages.size() - 1 : 0;
                return new BorrowedPaper(slot, group, group.pages.get(selected));
            }
        }
        throw PdfPagePlan.invalid("空白页第 " + (slot + 1) + " 组找不到指定方向的 PDF 来源，请调整顺序或选择固定纸张");
    }

    private static void readSizes(PdfPageSnapshots.Source source, List<BorrowedPaper> reads, List<PDRectangle> output) throws IOException {
        try (PDDocument pdf = PdfPageContent.open(source.path)) {
            int count = PdfPageContent.requirePageCount(pdf);
            for (BorrowedPaper entry : reads) {
                source.requireRevision(entry.group.revision);
                if (entry.page > count) {
                    throw PdfPagePlan.invalid("第 " + entry.page + " 页超出源 PDF 的 " + count + " 页");
                }
                PDPage page = pdf.getPage(entry.page - 1);
                output.set(entry.slot, visualPaper(page, entry.group.rotation));
            }
        }
    }

    /** 手工隔页和双面补页共用可视纸张尺寸，包括用户单位及实际旋转。@author WangYunL */
    static PDRectangle visualPaper(PDPage page, int furtherRotation) {
        PDRectangle crop = page.getCropBox();
        boolean swapped = (page.getRotation() + furtherRotation) % HALF_TURN != 0;
        float width = crop.getWidth() * page.getUserUnit();
        float height = crop.getHeight() * page.getUserUnit();
        if (!Float.isFinite(width) || !Float.isFinite(height) || width <= 0 || height <= 0) {
            throw PdfPagePlan.invalid("相邻来源页的纸张尺寸无效");
        }
        return oriented(width, height, swapped);
    }

    private static PDRectangle oriented(float width, float height, boolean swapped) {
        return swapped ? new PDRectangle(height, width) : new PDRectangle(width, height);
    }

    /** 空白组规格参与结果去重，已有来源页面组的标识继续沿用原规则。@author WangYunL */
    void appendIdentity(StringBuilder identity) {
        identity.append("\nblank/").append(count).append('/').append(paper.name()).append('/').append(landscape);
    }

    /** 相邻纸张总是来自明确选中的实际 PDF 页面。@author WangYunL */
    private static final class BorrowedPaper {
        final int slot;
        final PdfPagePlan.Group group;
        final int page;

        BorrowedPaper(int slot, PdfPagePlan.Group group, int page) {
            this.slot = slot;
            this.group = group;
            this.page = page;
        }
    }

    /** 固定尺寸与相对来源方向。@author WangYunL */
    private enum Paper {
        /** ISO A4 纸张。 */
        A4(PDRectangle.A4, 0),
        /** ISO A3 纸张。 */
        A3(PDRectangle.A3, 0),
        /** 北美信纸。 */
        LETTER(PDRectangle.LETTER, 0),
        /** 前方最近 PDF 来源组的最后一张选中页。 */
        PREVIOUS(null, -1),
        /** 后方最近 PDF 来源组的第一张选中页。 */
        NEXT(null, 1);

        private final PDRectangle standard;
        private final int direction;

        Paper(PDRectangle standard, int direction) {
            this.standard = standard;
            this.direction = direction;
        }

        static Paper read(String value) {
            try {
                return Paper.valueOf(value);
            } catch (IllegalArgumentException failure) {
                throw PdfPagePlan.invalid("请选择有效的空白页纸张");
            }
        }
    }
}
