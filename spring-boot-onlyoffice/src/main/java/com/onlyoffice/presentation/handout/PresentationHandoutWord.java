package com.onlyoffice.presentation.handout;

import com.onlyoffice.word.creation.MarkdownWordInline;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.poi.wp.usermodel.HeaderFooterType;
import org.apache.poi.xwpf.usermodel.ParagraphAlignment;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFHeaderFooter;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFStyle;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTPageMar;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTPageSz;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTSectPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTStyle;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STFldCharType;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STPageOrientation;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STStyleType;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * 将选定的原稿页写成可编辑的 Word 讲义，图文按张分页，纯文字提纲连续排列。
 *
 * @author WangYunL
 * @since 2026-12-19
 */
public final class PresentationHandoutWord {
    private static final int MAX_EDGE_POINTS = 1584;
    private static final int TWIPS_PER_POINT = 20;
    private static final float STANDARD_MARGIN = 42;
    private static final float NARROW_MARGIN = 28.35f;
    private static final int MARGIN_INSET = 12;
    private static final int LABEL_SIZE = 9;
    private static final int HEADING_SIZE = 15;
    private static final int BODY_SIZE = 11;
    private static final String HEADING = "Heading1";
    private static final String NORMAL = "Normal";
    private static final String HEADING_COLOR = "203B59";
    private static final String MARGIN_COLOR = "53687C";

    /**
     * 限制为静态写入入口。
     *
     * @author WangYunL
     * @since 2026-12-19
     */
    private PresentationHandoutWord() {
    }

    /**
     * 在预览转换前检查 Word 支持的纸张边长，校验通过后正常返回。
     *
     * @param style 已按用户选择的方向计算宽高的纸面参数
     * @throws ResponseStatusException 任一边长超过 22 英寸时返回 HTTP 400
     * @author WangYunL
     * @since 2026-12-19
     */
    public static void validatePaper(PresentationHandoutPdf.PageStyle style) {
        if (style.paper.getWidth() > MAX_EDGE_POINTS || style.paper.getHeight() > MAX_EDGE_POINTS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Word 讲义纸张边长最多 558.8 毫米");
        }
    }

    /**
     * 将讲义写入调用方提供的临时 DOCX 文件，原稿 PDF 生命周期由调用方管理。
     *
     * @param source 与原始幻灯片一一对应的 PDF，纯文字提纲传入 null
     * @param target 输出文件路径
     * @param slides 保留原始页号和隐藏状态的选定幻灯片列表
     * @param style 纸张、页边距、页码、边框和页眉页脚设置
     * @throws IOException 渲染原始画面或写入 Word 文件失败
     * @author WangYunL
     * @since 2026-12-19
     */
    public static void write(PDDocument source, Path target, List<PresentationHandoutPdf.Slide> slides,
                             PresentationHandoutPdf.PageStyle style) throws IOException {
        validatePaper(style);
        try (XWPFDocument word = new XWPFDocument()) {
            float margin = style.narrowMargins ? NARROW_MARGIN : STANDARD_MARGIN;
            configure(word, style, margin);
            PresentationHandoutPictures pictures = source == null ? null : new PresentationHandoutPictures(source, style, margin);
            boolean first = true;
            for (PresentationHandoutPdf.Slide slide : slides) {
                heading(word, slide, pictures == null || style.showSlideNumbers, pictures != null && !first);
                if (pictures != null) {
                    pictures.insert(word, slide.number);
                    XWPFParagraph label = word.createParagraph();
                    // POI 5.2.3 的 setKeepNext 直接读取段落属性，先为新段落建立属性节点。@author WangYunL 2026-12-19
                    label.getCTP().addNewPPr().addNewKeepNext();
                    label.setSpacingAfter(100);
                    text(label, "演讲者备注", BODY_SIZE, true, HEADING_COLOR);
                }
                String empty = pictures == null ? "此页无可提取文字。" : "此页无演讲者备注。";
                XWPFParagraph body = word.createParagraph();
                body.setSpacingBetween(1.25);
                body.setSpacingAfter(pictures == null ? 240 : 0);
                MarkdownWordInline.text(body, slide.notes.isEmpty() ? empty : slide.notes, 0, null);
                for (XWPFRun run : body.getRuns()) {
                    run.setFontSize(BODY_SIZE);
                }
                first = false;
            }
            try (OutputStream output = Files.newOutputStream(target)) {
                word.write(output);
            }
        }
    }

    /**
     * 建立文档共用的纸面、可导航标题样式和可选页眉页脚。
     *
     * @param word 当前写入的讲义
     * @param style 纸面及标记设置
     * @param margin 正文四周的页边距，单位为磅
     * @author WangYunL
     * @since 2026-12-19
     */
    private static void configure(XWPFDocument word, PresentationHandoutPdf.PageStyle style, float margin) {
        CTStyle normal = CTStyle.Factory.newInstance();
        normal.setType(STStyleType.PARAGRAPH);
        normal.setStyleId(NORMAL);
        normal.setDefault(true);
        normal.addNewName().setVal(NORMAL);
        word.createStyles().addStyle(new XWPFStyle(normal));
        CTStyle heading = CTStyle.Factory.newInstance();
        heading.setType(STStyleType.PARAGRAPH);
        heading.setStyleId(HEADING);
        heading.addNewName().setVal("heading 1");
        heading.addNewBasedOn().setVal(NORMAL);
        heading.addNewPPr().addNewOutlineLvl().setVal(BigInteger.ZERO);
        word.getStyles().addStyle(new XWPFStyle(heading));
        CTSectPr section = word.getDocument().getBody().addNewSectPr();
        if (!style.header.isEmpty()) {
            XWPFParagraph header = marginParagraph(word.createHeader(HeaderFooterType.DEFAULT));
            text(header, style.header, LABEL_SIZE, false, MARGIN_COLOR);
        }
        if (style.showPageNumbers || !style.footer.isEmpty()) {
            XWPFParagraph footer = marginParagraph(word.createFooter(HeaderFooterType.DEFAULT));
            footer.setAlignment(ParagraphAlignment.RIGHT);
            if (!style.footer.isEmpty()) {
                text(footer, style.footer, LABEL_SIZE, false, MARGIN_COLOR);
            }
            if (style.showPageNumbers) {
                pageNumber(footer, style.footer.isEmpty());
            }
        }
        PDRectangle paper = style.paper;
        CTPageSz size = section.addNewPgSz();
        size.setW(twips(paper.getWidth()));
        size.setH(twips(paper.getHeight()));
        size.setOrient(paper.getWidth() > paper.getHeight() ? STPageOrientation.LANDSCAPE : STPageOrientation.PORTRAIT);
        CTPageMar margins = section.addNewPgMar();
        margins.setLeft(twips(margin));
        margins.setRight(twips(margin));
        margins.setTop(twips(margin));
        margins.setBottom(twips(margin));
        margins.setHeader(twips(MARGIN_INSET));
        margins.setFooter(twips(MARGIN_INSET));
        margins.setGutter(BigInteger.ZERO);
    }

    /**
     * 换算 Word 纸张与页边距使用的长度单位。
     *
     * @param points 长度，以磅计
     * @return 取整后的二十分之一磅数
     * @author WangYunL
     * @since 2026-12-19
     */
    private static BigInteger twips(float points) {
        return BigInteger.valueOf(Math.round(points * TWIPS_PER_POINT));
    }

    /**
     * 复用页眉页脚部件的首段，并清除默认段间距。
     *
     * @param area 页眉或页脚
     * @return 可写入纸面标记的段落
     * @author WangYunL
     * @since 2026-12-19
     */
    private static XWPFParagraph marginParagraph(XWPFHeaderFooter area) {
        XWPFParagraph paragraph = area.getParagraphs().isEmpty() ? area.createParagraph() : area.getParagraphs().get(0);
        paragraph.setSpacingBefore(0);
        paragraph.setSpacingAfter(0);
        return paragraph;
    }

    /**
     * 生成成品实际页码域，备注跨页后由 Word 按排版结果计算。
     *
     * @param footer 待写入的页脚段落
     * @param standalone 页脚是否只显示页码
     * @author WangYunL
     * @since 2026-12-19
     */
    private static void pageNumber(XWPFParagraph footer, boolean standalone) {
        text(footer, standalone ? "第 " : "  ·  第 ", LABEL_SIZE, false, MARGIN_COLOR);
        footer.createRun().getCTR().addNewFldChar().setFldCharType(STFldCharType.BEGIN);
        footer.createRun().getCTR().addNewInstrText().setStringValue("PAGE");
        footer.createRun().getCTR().addNewFldChar().setFldCharType(STFldCharType.SEPARATE);
        text(footer, "1", LABEL_SIZE, false, MARGIN_COLOR);
        footer.createRun().getCTR().addNewFldChar().setFldCharType(STFldCharType.END);
        text(footer, " 页", LABEL_SIZE, false, MARGIN_COLOR);
    }

    /**
     * 在正文插入一级标题，依据版式决定段前分页，隐藏标志独立于原稿编号。
     *
     * @param word 当前写入的讲义
     * @param slide 对应的原始幻灯片
     * @param showNumber 是否展示原稿页号
     * @param newPage 当前标题是否另起一页
     * @author WangYunL
     * @since 2026-12-19
     */
    private static void heading(XWPFDocument word, PresentationHandoutPdf.Slide slide, boolean showNumber, boolean newPage) {
        XWPFParagraph heading = word.createParagraph();
        heading.setStyle(HEADING);
        heading.setKeepNext(true);
        if (newPage) {
            heading.setPageBreak(true);
        }
        heading.setSpacingBefore(0);
        heading.setSpacingAfter(180);
        String title = showNumber ? "第 " + slide.number + " 张幻灯片" : "幻灯片";
        text(heading, title + (slide.hidden ? " · 隐藏页" : ""), HEADING_SIZE, true, HEADING_COLOR);
    }

    /**
     * 为标题、纸面标记等短文本生成原生 Word 文字。
     *
     * @param paragraph 目标段落
     * @param value 文本内容
     * @param size 字号，单位为磅
     * @param bold 是否加粗
     * @param color 十六进制 RGB 文本颜色
     * @author WangYunL
     * @since 2026-12-19
     */
    private static void text(XWPFParagraph paragraph, String value, int size, boolean bold, String color) {
        XWPFRun run = paragraph.createRun();
        run.setBold(bold);
        run.setFontSize(size);
        run.setColor(color);
        run.setText(value);
    }
}
