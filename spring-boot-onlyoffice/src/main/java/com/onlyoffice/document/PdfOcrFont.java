package com.onlyoffice.document;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/** 固定空字形字体配合动态 Unicode 映射，文字层跨部署支持中英文字，不加载系统字体。@author WangYunL */
final class PdfOcrFont {
    private static final String FONT_NAME = "OfficeSearchLayer";
    private static final int MAX_CODES = 65534;
    private static final int CHUNK = 100;
    private static final int CHARACTER_WIDTH = 500;
    private static final int ASCENT = 800;
    private static final int DESCENT = -200;
    private static final int CAP_HEIGHT = 700;
    private static final int STEM = 80;
    private static final int INITIAL_CODES = 256;
    private static final int HALF_BYTE = 4;
    private static final int HEX_BASE = 16;
    private static final int HEX_MASK = HEX_BASE - 1;
    private static final int CODE_BITS = 16;
    private final Map<Integer, Integer> codes = new LinkedHashMap<>(INITIAL_CODES);
    final PDType0Font font;

    PdfOcrFont(PDDocument output, PdfOcrPlan plan) throws IOException {
        for (PdfOcrPlan.Page page : plan.pages) {
            for (PdfOcrPlan.Line line : page.lines) {
                line.text.codePoints().forEach(value -> codes.computeIfAbsent(value, unused -> codes.size() + 1));
            }
        }
        if (codes.size() > MAX_CODES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "识别文字种类过多，请缩小范围");
        }
        font = build(output);
    }

    String token(String text) {
        StringBuilder output = new StringBuilder("<");
        text.codePoints().forEach(value -> hex(output, codes.get(value)));
        return output.append("> Tj\n").toString();
    }

    private PDType0Font build(PDDocument output) throws IOException {
        COSDictionary root = new COSDictionary();
        root.setName(COSName.TYPE, "Font");
        root.setName(COSName.SUBTYPE, "Type0");
        root.setName(COSName.BASE_FONT, FONT_NAME);
        root.setName(COSName.ENCODING, "Identity-H");
        COSArray descendants = new COSArray();
        descendants.add(descendant(output));
        root.setItem(COSName.DESCENDANT_FONTS, descendants);
        root.setItem(COSName.TO_UNICODE, stream(output, unicodeMap().getBytes(StandardCharsets.US_ASCII)));
        return new PDType0Font(root);
    }

    private COSDictionary descendant(PDDocument output) throws IOException {
        COSDictionary fontData = new COSDictionary();
        fontData.setName(COSName.TYPE, "Font");
        fontData.setName(COSName.SUBTYPE, "CIDFontType2");
        fontData.setName(COSName.BASE_FONT, FONT_NAME);
        fontData.setInt(COSName.DW, CHARACTER_WIDTH);
        COSDictionary system = new COSDictionary();
        system.setItem(COSName.REGISTRY, new COSString("Adobe"));
        system.setItem(COSName.ORDERING, new COSString("Identity"));
        system.setInt(COSName.SUPPLEMENT, 0);
        fontData.setItem(COSName.CIDSYSTEMINFO, system);
        fontData.setItem(COSName.FONT_DESC, descriptor(output));
        byte[] glyphs = new byte[(codes.size() + 1) * 2];
        for (int i = 1; i <= codes.size(); i++) {
            glyphs[i * 2 + 1] = 1;
        }
        fontData.setItem(COSName.CID_TO_GID_MAP, stream(output, glyphs));
        return fontData;
    }

    private COSDictionary descriptor(PDDocument output) throws IOException {
        COSDictionary description = new COSDictionary();
        description.setName(COSName.TYPE, "FontDescriptor");
        description.setName(COSName.FONT_NAME, FONT_NAME);
        description.setInt(COSName.FLAGS, 4);
        description.setInt(COSName.ASCENT, ASCENT);
        description.setInt(COSName.DESCENT, DESCENT);
        description.setInt(COSName.CAP_HEIGHT, CAP_HEIGHT);
        description.setInt(COSName.STEM_V, STEM);
        description.setInt(COSName.ITALIC_ANGLE, 0);
        description.setItem(COSName.FONT_BBOX, new PDRectangle(0, DESCENT, CHARACTER_WIDTH, ASCENT - DESCENT));
        try (InputStream asset = PdfOcrFont.class.getResourceAsStream("/ocr/OfficeSearchLayer.ttf")) {
            if (asset == null) {
                throw new IOException("缺少文字层字体资源");
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            org.apache.pdfbox.io.IOUtils.copy(asset, bytes);
            PDStream stream = stream(output, bytes.toByteArray());
            stream.getCOSObject().setInt(COSName.LENGTH1, bytes.size());
            description.setItem(COSName.FONT_FILE2, stream);
        }
        return description;
    }

    /** Unicode 值由 UTF-16 码元组成，可表示扩展汉字等辅助平面字符。@author WangYunL */
    private String unicodeMap() {
        StringBuilder out = new StringBuilder("/CIDInit /ProcSet findresource begin\n12 dict begin\nbegincmap\n")
            .append("/CIDSystemInfo << /Registry (Adobe) /Ordering (UCS) /Supplement 0 >> def\n")
            .append("/CMapName /OfficeSearchUnicode def\n/CMapType 2 def\n1 begincodespacerange\n<0000> <FFFF>\nendcodespacerange\n");
        int remaining = codes.size();
        int count = 0;
        for (Map.Entry<Integer, Integer> code : codes.entrySet()) {
            if (count == 0) {
                out.append(Math.min(CHUNK, remaining)).append(" beginbfchar\n");
            }
            hex(out.append('<'), code.getValue());
            out.append("> <");
            for (char unit : Character.toChars(code.getKey())) {
                hex(out, unit);
            }
            out.append(">\n");
            remaining--;
            if (++count == CHUNK || remaining == 0) {
                out.append("endbfchar\n");
                count = 0;
            }
        }
        return out.append("endcmap\nCMapName currentdict /CMap defineresource pop\nend\nend\n").toString();
    }

    private static void hex(StringBuilder text, int value) {
        for (int shift = CODE_BITS - HALF_BYTE; shift >= 0; shift -= HALF_BYTE) {
            text.append(Character.forDigit((value >>> shift) & HEX_MASK, HEX_BASE));
        }
    }

    private static PDStream stream(PDDocument output, byte[] bytes) throws IOException {
        return new PDStream(output, new ByteArrayInputStream(bytes), COSName.FLATE_DECODE);
    }
}
