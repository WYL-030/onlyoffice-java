package com.onlyoffice.presentation.handout;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.presentation.slide.PresentationSlideMap;

import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** 校验纸张、版式及打印范围，保留源幻灯片的实际编号。@author WangYunL */
final class PresentationHandoutRequest {
    private static final int MAX_NOTE_TEXT = 250000;
    private static final int MAX_MARGIN_TEXT = 48;
    private static final String NOTES = "notes";
    private static final String FULL_SLIDE = "fullSlide";
    private static final String OUTLINE = "outline";
    private static final String TWO_SLIDES = "twoSlides";
    private static final String THREE_SLIDES = "threeSlides";
    private static final String FOUR_SLIDES = "fourSlides";
    private static final String SIX_SLIDES = "sixSlides";
    private static final String NINE_SLIDES = "nineSlides";
    private static final String A4 = "a4";
    private static final String A3 = "a3";
    private static final String A5 = "a5";
    private static final String LETTER = "letter";
    private static final String LEGAL = "legal";
    private static final String CUSTOM = "custom";
    private static final double POINTS_PER_MM = 72.0 / 25.4;
    private static final int MIN_PAPER_MM = 100;
    private static final int MAX_PAPER_MM = 5080;
    private static final String PORTRAIT = "portrait";
    private static final String LANDSCAPE = "landscape";
    private static final String BY_ROW = "row";
    private static final String BY_COLUMN = "column";
    private static final String STANDARD_MARGINS = "standard";
    private static final String NARROW_MARGINS = "narrow";
    private static final Pattern REVISION = Pattern.compile("[0-9a-f]{64}");
    final boolean includeNotes;
    final boolean outline;
    final int slidesPerSheet;
    final PresentationHandoutPdf.PageStyle pageStyle;
    final String expectedRevision;
    private final boolean includeHidden;
    private final PresentationHandoutSelection selection;

    private PresentationHandoutRequest(String layout, PresentationHandoutPdf.PageStyle pageStyle, boolean includeHidden,
                                       PresentationHandoutSelection selection, String expectedRevision) {
        // 一页一张只决定画面容量，讲稿读取由版式明确指定。@author WangYunL
        this.includeNotes = NOTES.equals(layout);
        this.outline = OUTLINE.equals(layout);
        this.slidesPerSheet = slidesPerSheet(layout);
        this.pageStyle = pageStyle;
        this.includeHidden = includeHidden;
        this.selection = selection;
        this.expectedRevision = expectedRevision;
    }

    static PresentationHandoutRequest read(JsonNode request) {
        String layout = request.path("layout").asText();
        PresentationHandoutPdf.PageStyle pageStyle = pageStyle(request);
        JsonNode hidden = request.path("includeHidden");
        if (!hidden.isMissingNode() && !hidden.isBoolean()) {
            throw invalid("隐藏幻灯片选项必须为布尔值");
        }
        return new PresentationHandoutRequest(layout, pageStyle, hidden.asBoolean(false),
            PresentationHandoutSelection.read(request), revision(request.path("expectedRevision")));
    }

    /** 从检查清单发起时，使用检查对应的原稿摘要约束生成。@author WangYunL */
    private static String revision(JsonNode value) {
        if (value.isMissingNode()) {
            return null;
        }
        if (!value.isTextual() || !REVISION.matcher(value.textValue()).matches()) {
            throw invalid("原稿版本摘要无效");
        }
        return value.textValue();
    }

    /** 页眉页脚采用单行纯文本，旧请求仍默认输出成品页码。@author WangYunL */
    private static PresentationHandoutPdf.PageStyle pageStyle(JsonNode request) {
        PDRectangle paper = paper(request);
        return new PresentationHandoutPdf.PageStyle(paper, marginText(request.path("headerText"), "页眉"),
            marginText(request.path("footerText"), "页脚"), enabled(request.path("showPageNumbers"), "成品页码"),
            columnFirst(request.path("slideOrder")), enabled(request.path("showSlideFrames"), "画面边框"),
            enabled(request.path("showSlideNumbers"), "原稿页码"), narrowMargins(request.path("margins")));
    }

    /** 标准页边距复用原纸面布局，窄边方案仍为纸面标记预留空间。@author WangYunL */
    private static boolean narrowMargins(JsonNode value) {
        String margins = value.isMissingNode() ? STANDARD_MARGINS : value.asText();
        if (!STANDARD_MARGINS.equals(margins) && !NARROW_MARGINS.equals(margins)) {
            throw invalid("请选择标准或窄页边距");
        }
        return NARROW_MARGINS.equals(margins);
    }

    /** 缺省时保持纸面原有显示，按布尔值分别控制。@author WangYunL */
    private static boolean enabled(JsonNode value, String label) {
        if (!value.isMissingNode() && !value.isBoolean()) {
            throw invalid(label + "开关必须为布尔值");
        }
        return value.asBoolean(true);
    }

    /** 讲义沿用按行的默认排列，允许多列版式按列填充。@author WangYunL */
    private static boolean columnFirst(JsonNode order) {
        String value = order.isMissingNode() ? BY_ROW : order.asText();
        if (!BY_ROW.equals(value) && !BY_COLUMN.equals(value)) {
            throw invalid("请选择按行或按列排列");
        }
        return BY_COLUMN.equals(value);
    }

    private static String marginText(JsonNode value, String label) {
        if (value.isMissingNode()) {
            return "";
        }
        if (!value.isTextual()) {
            throw invalid(label + "应为单行文字");
        }
        String text = value.textValue();
        boolean containsControl = text.chars().anyMatch(code -> Character.isISOControl(code) || code == '\u2028' || code == '\u2029');
        if (text.length() > MAX_MARGIN_TEXT || containsControl) {
            throw invalid(label + "应为不超过 " + MAX_MARGIN_TEXT + " 个字符的单行文字");
        }
        return text.trim();
    }

    /** 缺省方向保持纵向，横向使用真实纸面宽高参与排版。@author WangYunL */
    private static PDRectangle paper(JsonNode request) {
        String size = request.path("paper").asText();
        PDRectangle standard = CUSTOM.equals(size) ? customPaper(request) : standardPaper(size);
        JsonNode orientation = request.path("orientation");
        String direction = orientation.isMissingNode() ? PORTRAIT : orientation.asText();
        if (!PORTRAIT.equals(direction) && !LANDSCAPE.equals(direction)) {
            throw invalid("请选择纵向或横向纸张");
        }
        return LANDSCAPE.equals(direction) ? new PDRectangle(standard.getHeight(), standard.getWidth()) : standard;
    }

    /** 自定义短边和长边使用毫米，应用方向前先确认纸面可以正常排版。@author WangYunL */
    private static PDRectangle customPaper(JsonNode request) {
        double shortEdge = paperEdge(request.path("shortEdgeMm"));
        double longEdge = paperEdge(request.path("longEdgeMm"));
        if (shortEdge > longEdge) {
            throw invalid("自定义纸型短边须小于或等于长边");
        }
        return new PDRectangle((float) (shortEdge * POINTS_PER_MM), (float) (longEdge * POINTS_PER_MM));
    }

    private static double paperEdge(JsonNode node) {
        double edge = node.doubleValue();
        boolean withinRange = Double.isFinite(edge) && edge >= MIN_PAPER_MM && edge <= MAX_PAPER_MM;
        if (!node.isNumber() || !withinRange) {
            throw invalid("自定义纸型边长须在 100 至 5080 毫米之间");
        }
        return edge;
    }

    /** 单份和批量讲义采用同一套固定纸型尺寸。@author WangYunL */
    private static PDRectangle standardPaper(String size) {
        switch (size) {
            case A3:
                return PDRectangle.A3;
            case A4:
                return PDRectangle.A4;
            case A5:
                return PDRectangle.A5;
            case LETTER:
                return PDRectangle.LETTER;
            case LEGAL:
                return PDRectangle.LEGAL;
            default:
                throw invalid("请选择有效的讲义版式和纸张");
        }
    }

    /** 保留已有版式参数，并将网格版式转换为每张纸的幻灯片数量。@author WangYunL */
    private static int slidesPerSheet(String layout) {
        switch (layout) {
            case OUTLINE:
                return 0;
            case NOTES:
            case FULL_SLIDE:
                return 1;
            case TWO_SLIDES:
                return 2;
            case THREE_SLIDES:
                return 3;
            case FOUR_SLIDES:
                return 4;
            case SIX_SLIDES:
                return 6;
            case NINE_SLIDES:
                return 9;
            default:
                throw invalid("请选择有效的讲义版式和纸张");
        }
    }

    /** 先校验原始页码，再按隐藏状态筛选讲义内容。@author WangYunL */
    List<PresentationHandoutPdf.Slide> slides(PresentationSlideMap map) {
        List<Integer> numbers = selection.numbers(map.count);
        List<PresentationHandoutPdf.Slide> result = new ArrayList<>(numbers.size());
        int totalText = 0;
        for (int number : numbers) {
            boolean hidden = map.hiddenSlides.get(number - 1);
            if (!hidden || includeHidden) {
                String text = includeNotes || outline ? map.handoutText.get(number - 1) : "";
                totalText += text.length();
                if (totalText > MAX_NOTE_TEXT) {
                    throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE,
                        outline ? "所选范围的提纲过长，请缩小范围后分批导出" : "所选范围的讲稿过长，请缩小范围后分批导出");
                }
                result.add(new PresentationHandoutPdf.Slide(number, hidden, text));
            }
        }
        if (result.isEmpty()) {
            throw invalid("所选范围内没有可导出的幻灯片，可勾选包含隐藏页");
        }
        return result;
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
