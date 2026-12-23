package com.onlyoffice.pdf.page;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

/** 目录页和文字水印共用应用端 TrueType 字体，保存时仅嵌入所用字形。@author WangYunL */
@Component
public final class PdfOutputFonts {
    private static final int ASCII_LIMIT = 128;
    private static final String FONT_NAME = "NotoSansSC-VF.ttf";
    private static final String FONT_DIRECTORY = "pdf-fonts";
    private static final String DATA_DIRECTORY = "data";
    private final String configuredFont;

    PdfOutputFonts(@Value("${ONLYOFFICE_PDF_TOC_FONT:}") String configuredFont) {
        this.configuredFont = configuredFont.trim();
    }

    public PDFont load(PDDocument document, List<String> titles, String use) {
        Path path = fontPath();
        if (path != null && Files.isRegularFile(path)) {
            try {
                return PDType0Font.load(document, path.toFile());
            } catch (IOException | IllegalArgumentException failure) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    use + "字体无法读取，请检查 ONLYOFFICE_PDF_TOC_FONT 指定的 TrueType 字体", failure);
            }
        }
        if (!configuredFont.isEmpty() || titles.stream().anyMatch(title -> title.codePoints().anyMatch(code -> code >= ASCII_LIMIT))) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                use + "需要 TrueType 字体，请运行字体安装脚本或设置 ONLYOFFICE_PDF_TOC_FONT");
        }
        return new PDType1Font(Standard14Fonts.FontName.HELVETICA);
    }

    private Path fontPath() {
        if (!configuredFont.isEmpty()) {
            return Paths.get(configuredFont);
        }
        for (Path path : new Path[] {Paths.get(FONT_DIRECTORY, FONT_NAME), Paths.get(DATA_DIRECTORY, FONT_DIRECTORY, FONT_NAME)}) {
            if (Files.isRegularFile(path)) {
                return path;
            }
        }
        String windows = System.getenv("WINDIR");
        Path fallback = windows == null ? null : Paths.get(windows, "Fonts", "simhei.ttf");
        return fallback != null && Files.isRegularFile(fallback) ? fallback : null;
    }
}
