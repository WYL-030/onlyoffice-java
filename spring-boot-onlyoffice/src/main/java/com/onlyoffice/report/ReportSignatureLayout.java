package com.onlyoffice.report;

import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFStyle;
import org.apache.poi.xwpf.usermodel.XWPFStyles;
import org.apache.poi.xwpf.usermodel.TextAlignment;
import org.apache.poi.xwpf.usermodel.VerticalAlign;
import org.apache.poi.util.Units;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTDrawing;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTRPr;
import org.openxmlformats.schemas.drawingml.x2006.wordprocessingDrawing.CTInline;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 复核签名的同行布局及尺寸策略，供生成和最终签名共用。
 * @author WangYunL
 */
public final class ReportSignatureLayout {
    private static final Pattern REVIEW_LABEL = Pattern.compile("^(审核|复核)(人|医师|医生)?[：:]$");
    /** 【删除标识 2026-11-09】原72×24像素上限停用，签名过小，等比例放大至96×32像素。@author WangYunL */
    private static final int MAX_WIDTH = 96;
    private static final int MAX_HEIGHT = 32;
    /** 常用小字号页脚最多放大到 15 磅，给固定在下方的日期和页码留出空间。@author WangYunL */
    private static final int FOOTER_ENLARGED_HEIGHT = 20;

    private ReportSignatureLayout() {
    }

    /** 通过 POI 的运行区父对象取得签名段落，拒绝无法放置签名的对象。@author WangYunL */
    static XWPFParagraph paragraphOf(XWPFRun run) {
        if (!(run.getParent() instanceof XWPFParagraph)) {
            throw new ServiceException("签名位置不属于 Word 段落");
        }
        return (XWPFParagraph) run.getParent();
    }

    /** 在96×32像素范围内等比例显示签名，兼顾清晰度与底部签名行高度。@author WangYunL */
    public static int[] fit(int width, int height) {
        return fit(width, height, MAX_HEIGHT);
    }

    /** 按原栏字号适度放大页脚签名，兼顾笔迹可读性与日期、页码空间。@author WangYunL */
    static int[] fitFooterSignature(XWPFParagraph paragraph, int width, int height) {
        return fit(width, height, footerSignatureMaxHeight(paragraph));
    }

    /** 保留书写时微调后的等比例页脚签名，较早的小图和高图仍按当前尺寸处理。@author WangYunL */
    static boolean matchesFooterSignatureSize(int[] fitted, long width, long height) {
        int targetHeight = Units.pixelToEMU(fitted[1]);
        int heightTolerance = Units.toEMU(1);
        if (width <= 0 || height <= 0 || height < targetHeight - heightTolerance
            || height > targetHeight + heightTolerance) {
            return false;
        }
        double scaledWidth = Units.pixelToEMU(fitted[0]) * (height / (double) targetHeight);
        double targetWidth = Math.min(Units.pixelToEMU(MAX_WIDTH), scaledWidth);
        return Math.abs(width - targetWidth) <= Units.pixelToEMU(1);
    }

    private static int footerSignatureMaxHeight(XWPFParagraph paragraph) {
        double labelPixels = resolveLabelFontSize(paragraph) * Units.PIXEL_DPI / Units.POINT_DPI;
        int enlarged = Math.min(FOOTER_ENLARGED_HEIGHT, (int) Math.floor(labelPixels * 1.5));
        int maxHeight = Math.max((int) Math.floor(labelPixels), enlarged);
        return Math.max(1, Math.min(MAX_HEIGHT, maxHeight));
    }

    private static int[] fit(int width, int height, int maxHeight) {
        if (width <= 0 || height <= 0) {
            return new int[] {MAX_WIDTH, maxHeight};
        }
        double scale = Math.min((double) MAX_WIDTH / width, (double) maxHeight / height);
        return new int[] {Math.max(1, (int) Math.round(width * scale)),
            Math.max(1, (int) Math.round(height * scale))};
    }

    /**
     * 仅合并同一单元格内审核人标签和紧邻的纯图片段落，保留其他业务段落。
     * 同段软换行只在整个段落文字为审核人标签时移除。
     * @author WangYunL
     */
    public static void keepInline(XWPFRun pictureRun) {
        keepInlineAndGetRun(pictureRun);
    }

    /** 沿用原同行布局并返回合并后的实际 run，供缺少签名时原位写入姓名。@author WangYunL */
    public static XWPFRun keepInlineAndGetRun(XWPFRun pictureRun) {
        alignWithText(pictureRun);
        XWPFParagraph paragraph = paragraphOf(pictureRun);
        if (isReviewLabel(paragraph.getText())) {
            removeLineBreaks(paragraph);
            return pictureRun;
        }
        if (!(paragraph.getBody() instanceof XWPFTableCell)
            || !paragraph.getText().trim().isEmpty()) {
            return pictureRun;
        }
        XWPFTableCell cell = (XWPFTableCell) paragraph.getBody();
        List<XWPFParagraph> paragraphs = cell.getParagraphs();
        int index = paragraphs.indexOf(paragraph);
        if (index <= 0) {
            return pictureRun;
        }
        XWPFParagraph label = paragraphs.get(index - 1);
        if (!isReviewLabel(label.getText())) {
            return pictureRun;
        }
        removeLineBreaks(label);
        XWPFRun result = pictureRun;
        for (XWPFRun run : paragraph.getRuns()) {
            XWPFRun copied = label.createRun();
            copied.getCTR().set(run.getCTR().copy());
            if (run == pictureRun) {
                result = copied;
            }
        }
        cell.removeParagraph(index);
        // 合并后以实际标签段落为准，使签名与前面的审核人文字垂直居中。@author WangYunL
        alignWithText(result);
        return result;
    }

    /** 根据图片高度及标签字号调整行内基线，兼容ONLYOFFICE的实际排版。@author WangYunL */
    private static void alignWithText(XWPFRun pictureRun) {
        double imageHeight = 0;
        for (CTDrawing drawing : pictureRun.getCTR().getDrawingArray()) {
            for (CTInline inline : drawing.getInlineArray()) {
                if (inline.getExtent() != null) {
                    imageHeight = Math.max(imageHeight, (double) inline.getExtent().getCy() / Units.EMU_PER_POINT);
                }
            }
        }
        // 字符位置以半磅计，按两个中心的高度差移动；1像素姓名锚点不移动，避免姓名跟着偏移。@author WangYunL
        XWPFParagraph paragraph = paragraphOf(pictureRun);
        int position = imageHeight <= 1 ? 0 : -(int) Math.round(imageHeight - resolveLabelFontSize(paragraph));
        pictureRun.setTextPosition(position);
        pictureRun.setSubscript(VerticalAlign.BASELINE);
        // 【删除标识 2026-11-09】段落CENTER不能修正ONLYOFFICE行内图片偏高，改为基线及图片自身偏移。@author WangYunL
        paragraph.setVerticalAlignment(TextAlignment.BASELINE);
    }

    /** 优先读取标签的字号及字符样式，再沿段落样式继承查找，保留模板原字号。@author WangYunL */
    private static double resolveLabelFontSize(XWPFParagraph paragraph) {
        XWPFStyles styles = paragraph.getDocument().getStyles();
        for (XWPFRun run : paragraph.getRuns()) {
            if (run.text() == null || run.text().trim().isEmpty()) {
                continue;
            }
            Double size = run.getFontSizeAsDouble();
            if (size == null) {
                size = styleFontSize(styles, run.getStyle());
            }
            if (size != null && size > 0) {
                return size;
            }
        }
        Double size = styleFontSize(styles, paragraph.getStyleID());
        if (size == null && styles != null) {
            XWPFStyle normal = styles.getStyleWithName("Normal");
            if (normal == null) {
                normal = styles.getStyleWithName("正文");
            }
            if (normal != null) {
                size = styleFontSize(styles, normal.getStyleId());
            }
            if (size == null && styles.getDefaultRunStyle() != null) {
                size = styles.getDefaultRunStyle().getFontSizeAsDouble();
            }
        }
        // 旧模板未声明字号时采用报告常用五号字，仅用于计算偏移，不给文字强制设置字体。@author WangYunL
        return size != null && size > 0 ? size : 10.5;
    }

    /** 查找当前样式及basedOn链的字号，循环引用或缺失样式时回退到后续规则。@author WangYunL */
    private static Double styleFontSize(XWPFStyles styles, String styleId) {
        Set<String> visited = new HashSet<>();
        while (styles != null && styleId != null && visited.add(styleId)) {
            XWPFStyle style = styles.getStyle(styleId);
            if (style == null) {
                break;
            }
            CTRPr properties = style.getCTStyle().getRPr();
            if (properties != null && properties.sizeOfSzArray() > 0) {
                try {
                    double size = Double.parseDouble(properties.getSzArray(0).getVal().toString()) / 2;
                    if (size > 0) {
                        return size;
                    }
                } catch (NumberFormatException ignored) {
                    // 不改变模板样式，无法读取的字号继续按继承链查找。@author WangYunL
                }
            }
            styleId = style.getCTStyle().isSetBasedOn() ? style.getCTStyle().getBasedOn().getVal() : null;
        }
        return null;
    }

    private static boolean isReviewLabel(String text) {
        return text != null && REVIEW_LABEL.matcher(text.replaceAll("\\s+", "")).matches();
    }

    private static void removeLineBreaks(XWPFParagraph paragraph) {
        for (XWPFRun run : paragraph.getRuns()) {
            for (int i = run.getCTR().sizeOfBrArray() - 1; i >= 0; i--) {
                run.getCTR().removeBr(i);
            }
            for (int i = run.getCTR().sizeOfCrArray() - 1; i >= 0; i--) {
                run.getCTR().removeCr(i);
            }
        }
    }
}
