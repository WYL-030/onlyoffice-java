package com.onlyoffice.pdf.inspection;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget;
import org.apache.pdfbox.pdmodel.interactive.digitalsignature.PDSignature;
import org.apache.pdfbox.pdmodel.interactive.form.PDSignatureField;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** 仅报告 PDF 保存的签名字段及结构上的字节范围，不执行证书验签。@author WangYunL */
final class PdfSignatureInventory {
    private static final int MAX_FIELDS = 256;
    private static final int MAX_PAGES = 2000;
    private static final int MAX_TEXT = 256;
    private static final int RANGE_VALUES = 4;

    private PdfSignatureInventory() {
    }

    static Report inspect(PDDocument document, long size) {
        List<PDSignatureField> fields = document.getSignatureFields();
        List<Entry> entries = new ArrayList<>();
        if (!fields.isEmpty()) {
            Map<COSDictionary, Integer> pages = widgetPages(document);
            for (PDSignatureField field : fields.subList(0, Math.min(fields.size(), MAX_FIELDS))) {
                entries.add(new Entry(entries.size() + 1, field, page(field, pages), size));
            }
        }
        return new Report(entries, fields.size() > MAX_FIELDS);
    }

    /** 按页面注释的真实归属查找签名小部件，隐藏字段或无页面字段仍可读取。@author WangYunL */
    private static Map<COSDictionary, Integer> widgetPages(PDDocument document) {
        Map<COSDictionary, Integer> result = new IdentityHashMap<>();
        int number = 0;
        for (PDPage page : document.getPages()) {
            if (++number > MAX_PAGES) {
                break;
            }
            COSBase annotations = page.getCOSObject().getDictionaryObject(COSName.ANNOTS);
            if (annotations instanceof COSArray) {
                COSArray array = (COSArray) annotations;
                for (int index = 0; index < array.size(); index++) {
                    COSBase item = array.getObject(index);
                    if (item instanceof COSDictionary && COSName.WIDGET.equals(((COSDictionary) item).getCOSName(COSName.SUBTYPE))) {
                        result.putIfAbsent((COSDictionary) item, number);
                    }
                }
            }
        }
        return result;
    }

    private static Integer page(PDSignatureField field, Map<COSDictionary, Integer> pages) {
        for (PDAnnotationWidget widget : field.getWidgets()) {
            Integer number = pages.get(widget.getCOSObject());
            if (number != null) {
                return number;
            }
        }
        return null;
    }

    private static Long revisionEnd(PDSignature signature, long bytes) {
        COSBase range = signature.getCOSObject().getDictionaryObject(COSName.BYTERANGE);
        if (!(range instanceof COSArray) || ((COSArray) range).size() != RANGE_VALUES) {
            return null;
        }
        long[] values = new long[RANGE_VALUES];
        for (int index = 0; index < RANGE_VALUES; index++) {
            COSBase value = ((COSArray) range).getObject(index);
            if (!(value instanceof COSInteger)) {
                return null;
            }
            values[index] = ((COSInteger) value).longValue();
        }
        boolean firstValid = values[0] == 0 && values[1] > 0;
        boolean secondValid = values[2] > values[1] && values[2] < bytes;
        boolean endValid = values[3] > 0 && values[3] <= bytes - values[2];
        return firstValid && secondValid && endValid ? values[2] + values[3] : null;
    }

    private static String text(String value) {
        String data = value == null ? "" : value.trim();
        return data.codePointCount(0, data.length()) > MAX_TEXT
            ? data.substring(0, data.offsetByCodePoints(0, MAX_TEXT)) + "…" : data;
    }

    /** 文件记录的文本、时间与覆盖范围分别报告，不从它们推定签署身份。@author WangYunL */
    static final class Entry {
        public final int number;
        public final String field;
        public final Integer page;
        public final String name;
        public final String reason;
        public final Instant recordedTime;
        public final String subFilter;
        public final String coverage;
        public final Long trailingBytes;

        private Entry(int number, PDSignatureField field, Integer page, long size) {
            this.number = number;
            this.field = text(field.getFullyQualifiedName());
            this.page = page;
            PDSignature signed = field.getSignature();
            name = signed == null ? "" : text(signed.getName());
            reason = signed == null ? "" : text(signed.getReason());
            Calendar time = signed == null ? null : signed.getSignDate();
            recordedTime = time == null ? null : time.toInstant();
            subFilter = signed == null ? "" : text(signed.getSubFilter());
            Long end = signed == null ? null : revisionEnd(signed, size);
            trailingBytes = end == null ? null : size - end;
            coverage = coverage(signed, trailingBytes);
        }

        private static String coverage(PDSignature signature, Long remaining) {
            if (signature == null) {
                return "empty";
            }
            if (remaining == null) {
                return "invalid";
            }
            return remaining == 0 ? "end" : "trailing";
        }
    }

    /** 未填写的签名字段和已有签名字典同时纳入清单。@author WangYunL */
    static final class Report {
        public final List<Entry> entries;
        public final boolean truncated;

        private Report(List<Entry> entries, boolean truncated) {
            this.entries = entries;
            this.truncated = truncated;
        }
    }
}
