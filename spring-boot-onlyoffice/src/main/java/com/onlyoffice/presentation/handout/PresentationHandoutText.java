package com.onlyoffice.presentation.handout;

import org.apache.pdfbox.pdmodel.font.PDFont;

import java.io.IOException;
import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 按实际纸面字宽换行，保留段落与可搜索讲稿。@author WangYunL */
final class PresentationHandoutText {
    private static final float GLYPH_UNITS = 1000;
    private static final String PARAGRAPH_SEPARATOR = "\n";
    private static final int GLYPH_CAPACITY = 64;
    private final PDFont font;
    private final float size;
    private final Map<Integer, String> replacements = new HashMap<>(GLYPH_CAPACITY);
    private int missingGlyphs;

    PresentationHandoutText(PDFont font, float size) {
        this.font = font;
        this.size = size;
    }

    List<String> lines(String text, float width) throws IOException {
        List<String> lines = new ArrayList<>();
        for (String paragraph : text.split(PARAGRAPH_SEPARATOR, -1)) {
            wrap(supported(paragraph.replace("\t", "    ")), width, lines);
        }
        return lines;
    }

    int missingGlyphs() {
        return missingGlyphs;
    }

    private String supported(String paragraph) throws IOException {
        StringBuilder output = new StringBuilder();
        for (int offset = 0; offset < paragraph.length();) {
            int code = paragraph.codePointAt(offset);
            offset += Character.charCount(code);
            if (Character.isISOControl(code)) {
                output.append(' ');
                continue;
            }
            String value = replacements.get(code);
            if (value == null) {
                value = glyph(code);
                replacements.put(code, value);
            }
            if (value.startsWith("[U+")) {
                missingGlyphs++;
            }
            output.append(value);
        }
        return output.toString();
    }

    private String glyph(int code) throws IOException {
        String value = new String(Character.toChars(code));
        try {
            font.getStringWidth(value);
            return value;
        } catch (IllegalArgumentException unsupported) {
            // 字体缺字时用可定位的 Unicode 编号代替，避免静默丢失。@author WangYunL
            return "[U+" + Integer.toHexString(code).toUpperCase(Locale.ROOT) + "]";
        }
    }

    private void wrap(String paragraph, float limit, List<String> lines) throws IOException {
        BreakIterator boundaries = BreakIterator.getLineInstance(Locale.SIMPLIFIED_CHINESE);
        boundaries.setText(paragraph);
        StringBuilder line = new StringBuilder();
        float advance = 0;
        int start = boundaries.first();
        for (int end = boundaries.next(); end != BreakIterator.DONE; end = boundaries.next()) {
            String piece = paragraph.substring(start, end);
            float pieceWidth = width(piece);
            if (advance + pieceWidth > limit && line.length() > 0) {
                lines.add(line.toString());
                line.setLength(0);
                advance = 0;
            }
            if (pieceWidth > limit) {
                advance = splitPiece(piece, limit, line, lines);
            } else {
                line.append(piece);
                advance += pieceWidth;
            }
            start = end;
        }
        lines.add(line.toString());
    }

    private float splitPiece(String value, float limit, StringBuilder line, List<String> lines) throws IOException {
        float advance = 0;
        for (int offset = 0; offset < value.length();) {
            int code = value.codePointAt(offset);
            String glyph = new String(Character.toChars(code));
            offset += Character.charCount(code);
            float glyphWidth = width(glyph);
            if (line.length() > 0 && advance + glyphWidth > limit) {
                lines.add(line.toString());
                line.setLength(0);
                advance = 0;
            }
            line.append(glyph);
            advance += glyphWidth;
        }
        return advance;
    }

    private float width(String text) throws IOException {
        return font.getStringWidth(text) * size / GLYPH_UNITS;
    }
}
