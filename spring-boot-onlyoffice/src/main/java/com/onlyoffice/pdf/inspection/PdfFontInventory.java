package com.onlyoffice.pdf.inspection;

import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** 核对页面和 Form XObject 的字体资源声明，不解释页面操作符或加载字体程序。@author WangYunL */
final class PdfFontInventory {
    private static final int MAX_PAGES = 2000;
    private static final int MAX_FONTS = 1000;
    private static final int MAX_REFERENCES = 100000;
    private static final int MAX_DEPTH = 40;
    private static final int MAX_LABEL = 160;
    private static final Pattern SUBSET = Pattern.compile("^[A-Z]{6}\\+");
    private final Map<COSDictionary, Entry> fonts = new IdentityHashMap<>();
    private final List<Entry> entries = new ArrayList<>();
    private int visitedReferences;
    private int unreadable;
    private boolean truncated;

    static Report inspect(PDDocument document) {
        PdfFontInventory inventory = new PdfFontInventory();
        int page = 0;
        for (PDPage source : document.getPages()) {
            if (page >= MAX_PAGES || inventory.exhausted()) {
                inventory.truncated = true;
                break;
            }
            PDResources resource = source.getResources();
            page++;
            if (resource != null) {
                Set<COSDictionary> visited = Collections.newSetFromMap(new IdentityHashMap<>());
                inventory.resources(resource.getCOSObject(), page, visited, 0);
            }
        }
        return new Report(document.getNumberOfPages(), page, inventory.entries, inventory.unreadable, inventory.truncated);
    }

    private void resources(COSDictionary resources, int page, Set<COSDictionary> visited, int depth) {
        if (resources == null || !visited.add(resources)) {
            return;
        }
        if (depth > MAX_DEPTH || exhausted()) {
            truncated = true;
            return;
        }
        addFonts(dictionary(resources.getDictionaryObject(COSName.FONT)), page);
        COSDictionary objects = dictionary(resources.getDictionaryObject(COSName.XOBJECT));
        if (objects == null) {
            return;
        }
        for (COSName key : objects.keySet()) {
            if (!visit()) {
                return;
            }
            COSBase item = objects.getDictionaryObject(key);
            if (item instanceof COSStream && COSName.FORM.equals(((COSStream) item).getCOSName(COSName.SUBTYPE))) {
                resources(dictionary(((COSStream) item).getDictionaryObject(COSName.RESOURCES)), page, visited, depth + 1);
            }
        }
    }

    private void addFonts(COSDictionary resources, int page) {
        if (resources == null) {
            return;
        }
        for (COSName key : resources.keySet()) {
            if (!visit()) {
                return;
            }
            COSDictionary font = dictionary(resources.getDictionaryObject(key));
            if (font == null) {
                unreadable++;
                continue;
            }
            Entry entry = fonts.get(font);
            if (entry == null) {
                if (entries.size() >= MAX_FONTS) {
                    truncated = true;
                    continue;
                }
                entry = new Entry(entries.size() + 1, font, key);
                entries.add(entry);
                fonts.put(font, entry);
            }
            entry.pages.add(page);
        }
    }

    private boolean exhausted() {
        return visitedReferences >= MAX_REFERENCES;
    }

    private boolean visit() {
        if (exhausted()) {
            truncated = true;
            return false;
        }
        visitedReferences++;
        return true;
    }

    static COSDictionary dictionary(COSBase value) {
        return value instanceof COSDictionary ? (COSDictionary) value : null;
    }

    /** 字体以 PDF 对象身份归组，同一对象在多个页面声明时保留原始页号。@author WangYunL */
    static final class Entry {
        public final int number;
        public final String name;
        public final String type;
        public final boolean embedded;
        public final boolean inlineGlyphs;
        public final boolean subset;
        public final boolean unicode;
        public final Set<Integer> pages = new LinkedHashSet<>();

        private Entry(int number, COSDictionary font, COSName fallback) {
            this.number = number;
            String base = font.getNameAsString(COSName.BASE_FONT, font.getNameAsString(COSName.NAME, fallback.getName()));
            name = limit(base);
            type = limit(font.getNameAsString(COSName.SUBTYPE, "未知"));
            subset = SUBSET.matcher(base).find();
            inlineGlyphs = "Type3".equals(type) && dictionary(font.getDictionaryObject(COSName.CHAR_PROCS)) != null;
            COSDictionary descriptor = PdfFontDescriptor.read(font);
            embedded = PdfFontDescriptor.embedded(descriptor);
            COSBase mapping = font.getDictionaryObject(COSName.TO_UNICODE);
            unicode = mapping instanceof COSStream || mapping instanceof COSName;
        }

        private static String limit(String value) {
            return value.codePointCount(0, value.length()) > MAX_LABEL
                ? value.substring(0, value.offsetByCodePoints(0, MAX_LABEL)) + "…" : value;
        }
    }

    /** 返回原始页数及实际检查覆盖情况。@author WangYunL */
    static final class Report {
        public final int pages;
        public final int checkedPages;
        public final List<Entry> entries;
        public final int unreadable;
        public final boolean truncated;

        private Report(int pages, int checkedPages, List<Entry> entries, int unreadable, boolean truncated) {
            this.pages = pages;
            this.checkedPages = checkedPages;
            this.entries = entries;
            this.unreadable = unreadable;
            this.truncated = truncated;
        }
    }
}
