package com.onlyoffice.presentation.slide;

import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFSheet;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTheme;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static com.onlyoffice.presentation.slide.PresentationInspectionGeometry.child;

/** 将相同的字体声明归并为清单，并保留使用该部件的原始物理页。@author WangYunL */
final class PresentationFontInventory {
    private static final int MAX_ENTRIES = 1000;
    private static final String EMBEDDED = "嵌入清单";
    private final Map<String, Entry> fonts = new LinkedHashMap<>();
    private final Map<String, Set<String>> sheetFonts = new HashMap<>();
    private final Map<String, Map<String, String>> themes = new HashMap<>();
    private boolean truncated;

    static Report inspect(XMLSlideShow show) {
        List<XSLFSlide> slides = show.getSlides();
        if (slides.size() > PresentationSlideMap.MAX_SLIDES) {
            throw PresentationSlideMap.limit("单份演示文稿最多检查 160 张幻灯片");
        }
        PresentationFontInventory inventory = new PresentationFontInventory();
        Node root = show.getCTPresentation().getDomNode();
        Set<String> defaults = PresentationFontDeclarations.fonts(child(root, "defaultTextStyle"));
        for (int index = 0; index < slides.size(); index++) {
            inventory.slide(slides.get(index), index + 1, defaults);
        }
        inventory.embedded(child(root, "embeddedFontLst"));
        List<Entry> rows = new ArrayList<>(inventory.fonts.values());
        rows.sort(Comparator.comparing((Entry item) -> item.unresolved).reversed()
            .thenComparing(item -> item.name, String.CASE_INSENSITIVE_ORDER));
        return new Report(slides.size(), rows, inventory.truncated);
    }

    private void slide(XSLFSlide slide, int page, Set<String> defaults) {
        Map<String, String> theme = theme(slide.getTheme());
        append(sheet(slide), theme, "幻灯片", page);
        append(sheet(slide.getSlideLayout()), theme, "版式", page);
        append(sheet(slide.getSlideMaster()), theme, "母版", page);
        append(defaults, theme, "文稿默认样式", page);
    }

    private Set<String> sheet(XSLFSheet sheet) {
        return sheet == null ? java.util.Collections.emptySet() : sheetFonts.computeIfAbsent(sheet.getPackagePart().getPartName().getName(),
            key -> PresentationFontDeclarations.fonts(sheet.getXmlObject().getDomNode()));
    }

    private Map<String, String> theme(XSLFTheme theme) {
        return theme == null ? java.util.Collections.emptyMap() : themes.computeIfAbsent(theme.getPackagePart().getPartName().getName(),
            key -> PresentationFontDeclarations.theme(theme.getXmlObject().getDomNode()));
    }

    private void append(Set<String> names, Map<String, String> theme, String scope, int page) {
        for (String name : names) {
            boolean alias = PresentationFontDeclarations.alias(name);
            String resolved = alias ? theme.getOrDefault(name, "") : name;
            boolean unresolved = resolved.isEmpty();
            Entry entry = entry(unresolved ? name : resolved, unresolved);
            if (entry != null) {
                entry.scopes.add(scope);
                entry.pages.add(page);
                if (alias) {
                    entry.aliases.add(name);
                }
            }
        }
    }

    private void embedded(Element list) {
        for (Node node = list == null ? null : list.getFirstChild(); node != null; node = node.getNextSibling()) {
            String name = PresentationFontDeclarations.typeface(child(node, "font"));
            if (!name.isEmpty()) {
                Entry entry = entry(name, false);
                if (entry != null) {
                    entry.embedded = true;
                    entry.scopes.add(EMBEDDED);
                }
            }
        }
    }

    private Entry entry(String name, boolean unresolved) {
        String key = unresolved + ":" + name.toLowerCase(Locale.ROOT);
        Entry existing = fonts.get(key);
        if (existing != null) {
            return existing;
        }
        if (fonts.size() == MAX_ENTRIES) {
            truncated = true;
            return null;
        }
        Entry created = new Entry(name, unresolved);
        fonts.put(key, created);
        return created;
    }

    /** 字体记录给出声明来源与页号，嵌入字段仅代表包中的字体清单声明。@author WangYunL */
    static final class Entry {
        public final String name;
        public final boolean unresolved;
        public boolean embedded;
        public final Set<String> scopes = new LinkedHashSet<>();
        public final Set<String> aliases = new LinkedHashSet<>();
        public final Set<Integer> pages = new LinkedHashSet<>();

        private Entry(String name, boolean unresolved) {
            this.name = name;
            this.unresolved = unresolved;
        }
    }

    /** 清单与物理页数源自同一次已保存 PPTX。@author WangYunL */
    static final class Report {
        public final int pages;
        public final List<Entry> entries;
        public final boolean truncated;

        private Report(int pages, List<Entry> entries, boolean truncated) {
            this.pages = pages;
            this.entries = entries;
            this.truncated = truncated;
        }
    }
}
