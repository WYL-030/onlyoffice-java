package com.onlyoffice.pdf.navigation;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.pdf.page.PdfPagePlan;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.PDPageLabelRange;
import org.apache.pdfbox.pdmodel.common.PDPageLabels;

import java.util.ArrayList;
import java.util.List;

/** 按物理页起点管理 PDF 原生页码标签，每段延续至下一段之前。@author WangYunL */
final class PdfPageLabelPlan {
    private static final int MAX_SECTIONS = 24;
    private static final int MAX_PREFIX = 40;
    private static final int MAX_DECIMAL = 999999;
    private static final int MAX_ROMAN = 3999;
    private static final int MAX_LETTER = 2600;
    private final List<Section> sections;

    private PdfPageLabelPlan(List<Section> sections) {
        this.sections = sections;
    }

    static PdfPageLabelPlan read(JsonNode input) {
        if (!input.isArray() || input.isEmpty() || input.size() > MAX_SECTIONS) {
            throw PdfPagePlan.invalid("请填写 1 至 24 个页码标签区段");
        }
        List<Section> sections = new ArrayList<>(input.size());
        int previous = 0;
        for (JsonNode node : input) {
            Section section = new Section(node);
            boolean wrongFirst = previous == 0 && section.page != 1;
            if (section.page <= previous || wrongFirst) {
                throw PdfPagePlan.invalid("区段须从物理第 1 页开始，且按物理页码严格递增");
            }
            sections.add(section);
            previous = section.page;
        }
        return new PdfPageLabelPlan(sections);
    }

    PDPageLabels labels(PDDocument pdf) {
        int pages = pdf.getNumberOfPages();
        PDPageLabels result = new PDPageLabels(pdf);
        for (int index = 0; index < sections.size(); index++) {
            Section section = sections.get(index);
            if (section.page > pages) {
                throw PdfPagePlan.invalid("区段起始页超出 PDF 页数");
            }
            int lastPage = index + 1 < sections.size() ? sections.get(index + 1).page - 1 : pages;
            if (section.style != Style.FIXED && section.start + (long) lastPage - section.page > section.style.limit) {
                throw PdfPagePlan.invalid("第 " + section.page + " 页开始的区段超出所选编号格式范围");
            }
            result.setLabelItem(section.page - 1, section.range());
        }
        return result;
    }

    private static int positive(JsonNode node, String reason) {
        if (!node.isIntegralNumber() || !node.canConvertToInt() || node.intValue() < 1) {
            throw PdfPagePlan.invalid(reason);
        }
        return node.intValue();
    }

    /** 区段记录物理起始页、编号格式和可选前缀。@author WangYunL */
    private static final class Section {
        private final int page;
        private final Style style;
        private final int start;
        private final String prefix;

        private Section(JsonNode node) {
            page = positive(node.path("page"), "区段起始页须为正整数");
            try {
                style = Style.valueOf(node.path("style").asText());
            } catch (IllegalArgumentException failure) {
                throw PdfPagePlan.invalid("页码标签样式无效");
            }
            start = style == Style.FIXED ? 1 : positive(node.path("start"), "起始编号须为正整数");
            prefix = readPrefix(node.path("prefix"));
        }

        private static String readPrefix(JsonNode value) {
            if (value.isMissingNode()) {
                return "";
            }
            String text = value.asText("");
            if (!value.isTextual() || text.codePointCount(0, text.length()) > MAX_PREFIX || text.codePoints().anyMatch(Section::invalid)) {
                throw PdfPagePlan.invalid("标签前缀最多 40 个字符，请移除不可用字符");
            }
            return text;
        }

        private static boolean invalid(int point) {
            return Character.isISOControl(point) || Character.getType(point) == Character.SURROGATE;
        }

        private PDPageLabelRange range() {
            PDPageLabelRange range = new PDPageLabelRange();
            range.setStyle(style.pdfStyle);
            range.setPrefix(prefix);
            if (style != Style.FIXED) {
                range.setStart(start);
            }
            return range;
        }
    }

    /** 编号样式和上限在服务器统一核验。@author WangYunL */
    private enum Style {
        /** 十进制编号。 */
        DECIMAL(PDPageLabelRange.STYLE_DECIMAL, MAX_DECIMAL),
        /** 大写罗马数字。 */
        ROMAN_UPPER(PDPageLabelRange.STYLE_ROMAN_UPPER, MAX_ROMAN),
        /** 小写罗马数字。 */
        ROMAN_LOWER(PDPageLabelRange.STYLE_ROMAN_LOWER, MAX_ROMAN),
        /** 大写字母编号。 */
        LETTER_UPPER(PDPageLabelRange.STYLE_LETTERS_UPPER, MAX_LETTER),
        /** 小写字母编号。 */
        LETTER_LOWER(PDPageLabelRange.STYLE_LETTERS_LOWER, MAX_LETTER),
        /** 固定文字标签。 */
        FIXED(null, 0);

        private final String pdfStyle;
        private final int limit;

        Style(String pdfStyle, int limit) {
            this.pdfStyle = pdfStyle;
            this.limit = limit;
        }
    }
}
