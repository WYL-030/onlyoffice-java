package com.onlyoffice.presentation.handout;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.apache.poi.util.Units;
import org.apache.poi.xwpf.usermodel.ParagraphAlignment;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFPicture;
import org.openxmlformats.schemas.drawingml.x2006.main.CTLineProperties;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import javax.imageio.ImageIO;

/**
 * 逐张将讲义原稿画面渲染到 Word，并限制单页像素及整份讲义的嵌入图片体积。
 *
 * @author WangYunL
 * @since 2026-12-19
 */
final class PresentationHandoutPictures {
    private static final int MAX_EDGE_PIXELS = 1920;
    private static final int MAX_PIXELS = 2_100_000;
    private static final int PIXELS_PER_POINT = 3;
    private static final int MAX_PNG_BYTES = 384 * 1024;
    private static final long MAX_IMAGE_BYTES = 64L * 1024 * 1024;
    private static final int HALF_TURN = 180;
    private static final int LINE_EMU = 6350;
    private static final String PNG = "png";
    private static final String JPEG = "jpeg";
    private final PDDocument source;
    private final PDFRenderer renderer;
    private final double maxWidth;
    private final double maxHeight;
    private final boolean framed;
    private long imageBytes;

    /**
     * 建立单份讲义共用的渲染器，为标题和可编辑备注预留可用纸面高度。
     *
     * @param source 与原稿页号一一对应的 PDF
     * @param style 用户设置的纸面及边框选项
     * @param margin 正文四周的边距，单位为磅
     * @author WangYunL
     * @since 2026-12-19
     */
    PresentationHandoutPictures(PDDocument source, PresentationHandoutPdf.PageStyle style, float margin) {
        this.source = source;
        renderer = new PDFRenderer(source);
        renderer.setSubsamplingAllowed(true);
        maxWidth = style.paper.getWidth() - 2 * margin - 2;
        maxHeight = (style.paper.getHeight() - 2 * margin) * 0.5;
        framed = style.showSlideFrames;
    }

    /**
     * 按原始页号渲染并居中插入画面。栅格尺寸同时受纸面、最长边和总像素数限制。
     *
     * @param word 目标 Word 讲义
     * @param number 从 1 起算的源幻灯片物理页号
     * @throws IOException 渲染、编码或嵌入画面失败
     * @author WangYunL
     * @since 2026-12-19
     */
    void insert(XWPFDocument word, int number) throws IOException {
        if (number < 1 || number > source.getNumberOfPages()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "幻灯片原稿与预览页码不一致");
        }
        PDPage page = source.getPage(number - 1);
        PDRectangle box = page.getCropBox();
        boolean sideways = page.getRotation() % HALF_TURN != 0;
        double width = sideways ? box.getHeight() : box.getWidth();
        double height = sideways ? box.getWidth() : box.getHeight();
        if (!Double.isFinite(width) || !Double.isFinite(height) || width <= 0 || height <= 0) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "幻灯片画面尺寸无效");
        }
        double fit = Math.min(maxWidth / width, maxHeight / height);
        double pixelLimit = Math.min(MAX_EDGE_PIXELS / Math.max(width, height), Math.sqrt(MAX_PIXELS / (width * height)));
        float scale = (float) Math.min(fit * PIXELS_PER_POINT, pixelLimit);
        if (!Float.isFinite(scale) || scale <= 0 || Math.min(width, height) * scale < 1) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "幻灯片画面比例超出可渲染范围");
        }
        BufferedImage image = renderer.renderImage(number - 1, scale, ImageType.RGB);
        try {
            embed(word, image, Units.toEMU(width * fit), Units.toEMU(height * fit));
        } finally {
            image.flush();
        }
    }

    /**
     * 优先保留文字及图表的无损 PNG，较大画面使用 JPEG 控制文档体积。
     *
     * @param word 目标 Word 讲义
     * @param image 已按原稿方向渲染的画面
     * @param width 画面在文档中的宽度，单位为 EMU
     * @param height 画面在文档中的高度，单位为 EMU
     * @throws IOException 图像编码或嵌入 Word 失败
     * @author WangYunL
     * @since 2026-12-19
     */
    private void embed(XWPFDocument word, BufferedImage image, int width, int height) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ImageIO.write(image, PNG, bytes);
        boolean useJpeg = bytes.size() > MAX_PNG_BYTES;
        if (useJpeg) {
            bytes.reset();
            ImageIO.write(image, JPEG, bytes);
        }
        imageBytes += bytes.size();
        if (imageBytes > MAX_IMAGE_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "讲义图片超过 64 MiB，请缩小导出范围");
        }
        XWPFParagraph paragraph = word.createParagraph();
        paragraph.setAlignment(ParagraphAlignment.CENTER);
        paragraph.setSpacingBefore(0);
        paragraph.setSpacingAfter(180);
        int type = useJpeg ? XWPFDocument.PICTURE_TYPE_JPEG : XWPFDocument.PICTURE_TYPE_PNG;
        String name = useJpeg ? "幻灯片画面.jpeg" : "幻灯片画面.png";
        try (ByteArrayInputStream input = new ByteArrayInputStream(bytes.toByteArray())) {
            XWPFPicture picture = paragraph.createRun().addPicture(input, type, name, width, height);
            if (framed) {
                CTLineProperties line = picture.getCTPicture().getSpPr().addNewLn();
                line.setW(LINE_EMU);
                line.addNewSolidFill().addNewSrgbClr().setVal(new byte[] {(byte) 0xB1, (byte) 0xBF, (byte) 0xCD});
            }
        } catch (InvalidFormatException invalid) {
            throw new IOException("无法将幻灯片画面写入 Word 讲义", invalid);
        }
    }
}
