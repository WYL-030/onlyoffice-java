package com.onlyoffice.pdf.annotation;

import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationFreeText;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAppearanceDictionary;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream;
import org.apache.pdfbox.util.Matrix;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 为缺少外观的自由文字批注嵌入绘制结果，让阅读器可以显示中文。@author WangYunL */
final class PdfAnnotationAppearance {
    private static final int MAX_CHARS = 2000;
    private static final int MAX_ANNOTATIONS = 300;
    private static final int MAX_PIXELS = 1000000;
    private static final int MAX_EDGE = 2400;
    private static final int RASTER_SCALE = 3;
    private static final int FULL_TURN = 360;
    private static final int QUARTER_TURN = 90;
    private static final int HALF_TURN = 180;
    private static final int THREE_QUARTERS = 270;
    private static final float DEFAULT_SIZE = 10;
    private static final double LINE_HEIGHT = 1.2;
    private static final double ASCENT = 0.94;
    private static final String NUMBER = "([0-9]*\\.?[0-9]+)";
    private static final Pattern TEXT_SIZE = Pattern.compile(NUMBER + "\\s+Tf\\b");
    private static final Pattern TEXT_RGB = Pattern.compile(NUMBER + "\\s+" + NUMBER + "\\s+" + NUMBER + "\\s+rg\\b");
    private final Path fontPath;

    PdfAnnotationAppearance(Path data) {
        fontPath = data.resolve("document-fonts").resolve("NotoSansCJKsc-Regular.otf");
    }

    boolean addMissing(PDDocument document) throws IOException {
        List<PDAnnotationFreeText> missing = new ArrayList<>();
        for (PDPage page : document.getPages()) {
            for (PDAnnotation annotation : page.getAnnotations()) {
                if (needsAppearance(annotation)) {
                    if (missing.size() >= MAX_ANNOTATIONS) {
                        throw invalid("需要生成外观的文字批注过多");
                    }
                    missing.add((PDAnnotationFreeText) annotation);
                }
            }
        }
        if (missing.isEmpty()) {
            return false;
        }
        try (PdfAppearanceGlyphs managed = PdfAppearanceGlyphs.open(fontPath)) {
            for (PDAnnotationFreeText annotation : missing) {
                add(document, annotation, managed);
            }
        }
        return true;
    }

    private static boolean needsAppearance(PDAnnotation annotation) {
        String text = annotation.getContents();
        return annotation instanceof PDAnnotationFreeText && annotation.getNormalAppearanceStream() == null
            && text != null && !text.trim().isEmpty();
    }

    private void add(PDDocument document, PDAnnotationFreeText annotation, PdfAppearanceGlyphs managed) throws IOException {
        String text = annotation.getContents();
        PDRectangle box = annotation.getRectangle();
        if (text.length() > MAX_CHARS || box == null || !dimension(box.getWidth()) || !dimension(box.getHeight())) {
            throw invalid("文字批注过长或在页面上的区域无效");
        }
        int angle = Math.floorMod(annotation.getCOSObject().getInt(COSName.ROTATE, 0), FULL_TURN);
        boolean side = angle == QUARTER_TURN || angle == THREE_QUARTERS;
        float width = side ? box.getHeight() : box.getWidth();
        float height = side ? box.getWidth() : box.getHeight();
        BufferedImage image = raster(text, width, height, annotation.getDefaultAppearance(), managed);
        PDAppearanceStream appearance = new PDAppearanceStream(document);
        appearance.setBBox(new PDRectangle(box.getWidth(), box.getHeight()));
        appearance.setResources(new PDResources());
        try (PDPageContentStream stream = new PDPageContentStream(document, appearance)) {
            stream.transform(rotation(angle, box));
            stream.drawImage(LosslessFactory.createFromImage(document, image), 0, 0, width, height);
        } finally {
            image.flush();
        }
        PDAppearanceDictionary state = new PDAppearanceDictionary();
        state.setNormalAppearance(appearance);
        annotation.setAppearance(state);
    }

    private BufferedImage raster(String text, float width, float height, String style, PdfAppearanceGlyphs managed) throws IOException {
        double scale = Math.min(RASTER_SCALE, Math.sqrt(MAX_PIXELS / ((double) width * height)));
        scale = Math.min(scale, MAX_EDGE / Math.max(width, height));
        int pixelsWide = Math.max(1, (int) Math.ceil(width * scale));
        int pixelsHigh = Math.max(1, (int) Math.ceil(height * scale));
        BufferedImage image = new BufferedImage(pixelsWide, pixelsHigh, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.scale(pixelsWide / (double) width, pixelsHigh / (double) height);
            graphics.setColor(color(style));
            float size = size(style);
            if (managed != null && managed.supports(text)) {
                paintOutlines(graphics, managed, text, width, height, size);
            } else {
                graphics.setFont(font(text).deriveFont(size));
                paintLines(graphics, text, width, height);
            }
            return image;
        } finally {
            graphics.dispose();
        }
    }

    private static void paintOutlines(Graphics2D graphics, PdfAppearanceGlyphs managed, String text, float width, float height, float size)
        throws IOException {
        String[] lines = text.split("\\R", -1);
        double padding = Math.min(2, Math.min(width, height) / 5);
        double widest = 1;
        for (String line : lines) {
            widest = Math.max(widest, managed.width(line, size));
        }
        double rowHeight = size * LINE_HEIGHT;
        graphics.translate(padding, padding);
        graphics.scale(Math.min(1, (width - padding * 2) / widest), Math.min(1, (height - padding * 2) / (rowHeight * lines.length)));
        for (int i = 0; i < lines.length; i++) {
            managed.draw(graphics, lines[i], size, size * ASCENT + i * rowHeight);
        }
    }

    private static void paintLines(Graphics2D graphics, String text, float width, float height) {
        String[] lines = text.split("\\R", -1);
        FontMetrics metrics = graphics.getFontMetrics();
        float padding = Math.min(2, Math.min(width, height) / 5);
        float needed = 1;
        for (String line : lines) {
            needed = Math.max(needed, metrics.stringWidth(line));
        }
        double horizontal = Math.min(1, (width - padding * 2) / needed);
        double vertical = Math.min(1, (height - padding * 2) / (metrics.getHeight() * lines.length));
        graphics.translate(padding, padding);
        graphics.scale(horizontal, vertical);
        for (int index = 0; index < lines.length; index++) {
            graphics.drawString(lines[index], 0, metrics.getAscent() + index * metrics.getHeight());
        }
    }

    /** 托管字体无法覆盖的字符使用系统字体，不写入空白外观。@author WangYunL */
    private static Font font(String text) {
        String letters = text.replaceAll("\\s", "");
        Font fallback = new Font(Font.SANS_SERIF, Font.PLAIN, 1);
        if (fallback.canDisplayUpTo(letters) < 0) {
            return fallback;
        }
        throw invalid("当前服务器字体无法显示批注中的部分文字，请检查已安装字体");
    }

    private static float size(String style) {
        Matcher size = TEXT_SIZE.matcher(style == null ? "" : style);
        return size.find() ? Math.max(1, Math.min(200, Float.parseFloat(size.group(1)))) : DEFAULT_SIZE;
    }

    private static Color color(String style) {
        Matcher rgb = TEXT_RGB.matcher(style == null ? "" : style);
        return rgb.find() ? new Color(channel(rgb.group(1)), channel(rgb.group(2)), channel(rgb.group(3))) : Color.BLACK;
    }

    private static float channel(String component) {
        return Math.min(1, Float.parseFloat(component));
    }

    private static boolean dimension(float value) {
        return Float.isFinite(value) && value > 0;
    }

    private static Matrix rotation(int angle, PDRectangle box) {
        switch (angle) {
            case QUARTER_TURN: return new Matrix(0, 1, -1, 0, box.getWidth(), 0);
            case HALF_TURN: return new Matrix(-1, 0, 0, -1, box.getWidth(), box.getHeight());
            case THREE_QUARTERS: return new Matrix(0, -1, 1, 0, 0, box.getHeight());
            default: return new Matrix();
        }
    }

    private static ResponseStatusException invalid(String reason) {
        return new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, reason);
    }
}
