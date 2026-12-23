package com.onlyoffice.pdf.layout;

import com.onlyoffice.pdf.copy.PdfCopyService;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSBoolean;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.StringJoiner;

/** 只在 PDF 目录写入明确修改的打印设置，并核对输出所存值。@author WangYunL */
@Service
final class PdfPrintPreferenceCopies {
    private static final float PRINT_PREFERENCES_VERSION = 1.7f;
    private static final int PAIR = 2;
    private final PdfCopyService copies;

    PdfPrintPreferenceCopies(PdfCopyService copies) {
        this.copies = copies;
    }

    Summary inspect(String id, Instant version) throws IOException {
        return copies.inspect(id, version, PdfPrintPreferenceCopies::summary);
    }

    PdfCopyService.Download create(String id, PdfPrintPreferencePlan plan) throws IOException {
        return copies.create(id, plan.version, "-打印设置副本", (pdf, output) -> write(pdf, output, plan));
    }

    private static Summary summary(PDDocument pdf) {
        COSDictionary preferences = preferences(pdf);
        int pages = pdf.getNumberOfPages();
        Map<String, Object> settings = new LinkedHashMap<>(PdfPrintPreferencePlan.Field.values().length);
        for (PdfPrintPreferencePlan.Field field : PdfPrintPreferencePlan.Field.values()) {
            COSBase value = preferences == null ? null : preferences.getDictionaryObject(field.name);
            settings.put(field.key, value(field, value, pages));
        }
        return new Summary(pages, settings);
    }

    private static COSDictionary preferences(PDDocument pdf) {
        return pdf.getDocumentCatalog().getCOSObject().getCOSDictionary(COSName.VIEWER_PREFERENCES);
    }

    private static Object value(PdfPrintPreferencePlan.Field field, COSBase stored, int pages) {
        switch (field) {
            case SCALING:
            case DUPLEX:
                if (stored instanceof COSName) {
                    String name = ((COSName) stored).getName();
                    return field.allows(name) && !"AppDefault".equals(name) ? name : null;
                }
                break;
            case TRAY:
                return stored instanceof COSBoolean ? ((COSBoolean) stored).getValue() : null;
            case COPIES:
                if (stored instanceof COSInteger) {
                    long number = ((COSInteger) stored).longValue();
                    return PdfPrintPreferencePlan.validCopies(number) ? (int) number : null;
                }
                break;
            case RANGE:
                return stored instanceof COSArray ? range((COSArray) stored, pages) : null;
            default:
                break;
        }
        return null;
    }

    private static String range(COSArray array, int pages) {
        if (array.size() == 0 || array.size() % PAIR != 0) {
            return null;
        }
        int previous = 0;
        StringJoiner labels = new StringJoiner(",");
        for (int index = 0; index < array.size(); index += PAIR) {
            int first = page(array.getObject(index), pages);
            int last = page(array.getObject(index + 1), pages);
            if (first <= previous || last < first) {
                return null;
            }
            labels.add(first == last ? Integer.toString(first) : first + "-" + last);
            previous = last;
        }
        return labels.toString();
    }

    private static int page(COSBase value, int pages) {
        long number = value instanceof COSInteger ? ((COSInteger) value).longValue() : 0;
        return number > 0 && number <= pages ? (int) number : 0;
    }

    private static void write(PDDocument pdf, Path output, PdfPrintPreferencePlan plan) throws IOException {
        Map<COSName, COSBase> updates = plan.updates(pdf.getNumberOfPages());
        COSDictionary existing = preferences(pdf);
        COSDictionary target = existing == null ? new COSDictionary() : existing;
        for (Map.Entry<COSName, COSBase> update : updates.entrySet()) {
            target.setItem(update.getKey(), update.getValue());
        }
        if (target.size() == 0) {
            pdf.getDocumentCatalog().getCOSObject().removeItem(COSName.VIEWER_PREFERENCES);
        } else if (existing == null) {
            pdf.getDocumentCatalog().getCOSObject().setItem(COSName.VIEWER_PREFERENCES, target);
        }
        if (updates.values().stream().anyMatch(Objects::nonNull) && pdf.getVersion() < PRINT_PREFERENCES_VERSION) {
            pdf.setVersion(PRINT_PREFERENCES_VERSION);
        }
        Summary expected = summary(pdf);
        pdf.save(output.toFile());
        try (PDDocument written = Loader.loadPDF(output.toFile(), IOUtils.createTempFileOnlyStreamCache())) {
            Summary actual = summary(written);
            if (expected.pages != actual.pages || !expected.settings.equals(actual.settings)) {
                throw new IOException("PDF 打印设置副本复核失败");
            }
        }
    }

    /** 无目录值的选项由阅读器决定。@author WangYunL */
    static final class Summary {
        public final int pages;
        public final Map<String, Object> settings;

        private Summary(int pages, Map<String, Object> settings) {
            this.pages = pages;
            this.settings = settings;
        }
    }
}
