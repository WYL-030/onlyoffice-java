package com.onlyoffice.pdf.annotation;

import org.apache.fontbox.cff.CFFCIDFont;
import org.apache.fontbox.cff.CFFFont;
import org.apache.fontbox.ttf.CmapLookup;
import org.apache.fontbox.ttf.OTFParser;
import org.apache.fontbox.ttf.OpenTypeFont;
import org.apache.pdfbox.io.RandomAccessReadBufferedFile;

import java.awt.Graphics2D;
import java.awt.geom.AffineTransform;
import java.io.Closeable;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Java 8 的部分环境无法直接绘制 CJK OpenType 字体，使用 FontBox 提供的轮廓。@author WangYunL */
final class PdfAppearanceGlyphs implements Closeable {
    private final OpenTypeFont font;
    private final CFFFont cff;
    private final CmapLookup cmap;
    private final int units;

    private PdfAppearanceGlyphs(OpenTypeFont font) throws IOException {
        this.font = font;
        cff = font.getCFF().getFont();
        cmap = font.getUnicodeCmapLookup();
        units = font.getUnitsPerEm();
    }

    static PdfAppearanceGlyphs open(Path path) throws IOException {
        if (!Files.isRegularFile(path)) {
            return null;
        }
        RandomAccessReadBufferedFile input = new RandomAccessReadBufferedFile(path);
        try {
            return new PdfAppearanceGlyphs(new OTFParser().parse(input));
        } catch (IOException | RuntimeException failure) {
            input.close();
            throw failure;
        }
    }

    boolean supports(String text) {
        return text.codePoints().allMatch(value -> Character.isWhitespace(value) || cmap.getGlyphId(value) != 0);
    }

    double width(String line, float size) throws IOException {
        long advance = 0;
        for (int value : line.codePoints().toArray()) {
            advance += font.getAdvanceWidth(cmap.getGlyphId(value));
        }
        return advance * (size / (double) units);
    }

    void draw(Graphics2D graphics, String line, float size, double baseline) throws IOException {
        double x = 0;
        double factor = size / (double) units;
        for (int value : line.codePoints().toArray()) {
            int glyph = cmap.getGlyphId(value);
            if (!Character.isWhitespace(value)) {
                int character = cff instanceof CFFCIDFont ? cff.getCharset().getCIDForGID(glyph) : glyph;
                AffineTransform transform = new AffineTransform(factor, 0, 0, -factor, x, baseline);
                graphics.fill(transform.createTransformedShape(cff.getType2CharString(character).getPath()));
            }
            x += font.getAdvanceWidth(glyph) * factor;
        }
    }

    @Override
    public void close() throws IOException {
        font.close();
    }
}
