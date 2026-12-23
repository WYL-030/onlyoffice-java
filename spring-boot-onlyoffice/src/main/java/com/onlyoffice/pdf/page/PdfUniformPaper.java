package com.onlyoffice.pdf.page;

import com.fasterxml.jackson.databind.JsonNode;

import org.apache.pdfbox.pdmodel.common.PDRectangle;

/** 校验统一纸张选项，提供源页、隔页和目录可共用的成品纸张尺寸。@author WangYunL */
public final class PdfUniformPaper {
    private static final String SETTING = "uniformPaper";
    private static final String PAPER = "paper";
    private static final String ORIENTATION = "orientation";
    private static final String MARGIN = "marginMm";
    private static final double DEFAULT_MARGIN = 10;
    private static final double MAX_MARGIN = 35;
    private static final float POINTS_PER_MM = 72f / 25.4f;
    private final Paper paper;
    private final Orientation orientation;
    private final double marginMm;

    private PdfUniformPaper(Paper paper, Orientation orientation, double marginMm) {
        this.paper = paper;
        this.orientation = orientation;
        this.marginMm = marginMm;
    }

    static PdfUniformPaper read(JsonNode request) {
        JsonNode setting = request.path(SETTING);
        if (setting.isMissingNode() || setting.isNull()) {
            return null;
        }
        if (!setting.isObject()) {
            throw PdfPagePlan.invalid("统一纸张选项须为对象");
        }
        Paper paper = option(Paper.class, setting.path(PAPER).asText(), "请选择 A4、A3 或 Letter 纸张");
        Orientation orientation = option(Orientation.class, setting.path(ORIENTATION).asText("AUTO"), "请选择有效的成品纸张方向");
        JsonNode margin = setting.path(MARGIN);
        double millimeters = margin.isMissingNode() ? DEFAULT_MARGIN : margin.doubleValue();
        boolean validNumber = margin.isMissingNode() || margin.isNumber();
        if (!validNumber || !Double.isFinite(millimeters) || millimeters < 0 || millimeters > MAX_MARGIN) {
            throw PdfPagePlan.invalid("统一纸张页边距须为 0 至 35 毫米");
        }
        return new PdfUniformPaper(paper, orientation, millimeters);
    }

    private static <T extends Enum<T>> T option(Class<T> type, String text, String error) {
        try {
            return Enum.valueOf(type, text);
        } catch (IllegalArgumentException failure) {
            throw PdfPagePlan.invalid(error);
        }
    }

    /** 图片合成与页面整理共用固定规格。@author WangYunL */
    public static PDRectangle standardSize(String name) {
        return option(Paper.class, name, "请选择 A4、A3 或 Letter 纸张").size;
    }

    PDRectangle size(boolean sourceLandscape) {
        boolean landscape = orientation == Orientation.LANDSCAPE || (orientation == Orientation.AUTO && sourceLandscape);
        PDRectangle standard = paper.size;
        return landscape ? new PDRectangle(standard.getHeight(), standard.getWidth())
            : new PDRectangle(standard.getWidth(), standard.getHeight());
    }

    float margin() {
        return (float) (marginMm * POINTS_PER_MM);
    }

    /** 仍按完整生成选项区分结果文件，关闭统一纸张时沿用历史标识。@author WangYunL */
    void appendIdentity(StringBuilder identity) {
        identity.append("\nuniform-paper/").append(paper).append('/').append(orientation).append('/').append(marginMm);
    }

    /** 页面整理可使用的固定规格。@author WangYunL */
    private enum Paper {
        /** ISO A4 纸张。 */
        A4(PDRectangle.A4),
        /** ISO A3 纸张。 */
        A3(PDRectangle.A3),
        /** 北美信纸。 */
        LETTER(PDRectangle.LETTER);

        private final PDRectangle size;

        Paper(PDRectangle size) {
            this.size = size;
        }
    }

    /** 统一纸张时的摆放方向。@author WangYunL */
    private enum Orientation {
        /** 随源页旋转后的可视方向。 */
        AUTO,
        /** 所有纸张使用纵向。 */
        PORTRAIT,
        /** 所有纸张使用横向。 */
        LANDSCAPE
    }
}
