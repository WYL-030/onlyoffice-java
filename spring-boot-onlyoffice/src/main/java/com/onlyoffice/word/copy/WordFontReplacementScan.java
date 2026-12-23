package com.onlyoffice.word.copy;

import com.onlyoffice.word.inspection.WordFontInventory;
import com.onlyoffice.word.xml.WordFormattingValues;
import com.onlyoffice.word.xml.WordMarkPart;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.w3c.dom.Attr;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

import java.util.EnumMap;
import java.util.Map;

/** 逐个匹配直接字体属性；主题覆写和符号字形继续沿用文档原配置。@author WangYunL */
public final class WordFontReplacementScan {
    private static final int MAX_MATCHES = 200000;
    private static final String RUN_FONTS = "rFonts";
    private static final String THEME_SUFFIX = "Theme";
    private final WordFontReplacement plan;
    private final boolean apply;
    final Report report;

    WordFontReplacementScan(WordFontReplacement plan, boolean apply, String revision) {
        this.plan = plan;
        this.apply = apply;
        report = new Report(revision);
    }

    boolean process(Document document, WordFontInventory.Source source) {
        int count = report.matched;
        WordFontInventory.visit(document, element -> inspect(element, source));
        return report.matched != count;
    }

    private void inspect(Element element, WordFontInventory.Source source) {
        if (RUN_FONTS.equals(WordMarkPart.wordName(element))) {
            for (String field : WordFontInventory.RUN_NAMES) {
                Attr attr = element.getAttributeNodeNS(element.getNamespaceURI(), field);
                if (matches(attr)) {
                    if (hasThemeOverride(element, field)) {
                        report.themeOverrides++;
                        checkLimit();
                    } else {
                        replace(attr, source);
                    }
                }
            }
        } else if (WordFontInventory.drawingElement(element)) {
            String type = element.getLocalName();
            boolean textFont = "latin".equals(type) || "ea".equals(type) || "cs".equals(type);
            if (textFont) {
                Attr attr = element.getAttributeNode("typeface");
                if (matches(attr)) {
                    replace(attr, source);
                }
            }
        }
    }

    private boolean matches(Attr attr) {
        return attr != null && plan.from.equalsIgnoreCase(attr.getValue().trim());
    }

    private static boolean hasThemeOverride(Element element, String field) {
        if (!WordFormattingValues.attribute(element, field + THEME_SUFFIX).trim().isEmpty()) {
            return true;
        }
        return "cs".equals(field) && !WordFormattingValues.attribute(element, "cstheme").trim().isEmpty();
    }

    private void replace(Attr attr, WordFontInventory.Source source) {
        report.matched++;
        checkLimit();
        report.sources.merge(source, 1, Integer::sum);
        if (apply) {
            attr.setValue(plan.to);
        }
    }

    private void checkLimit() {
        if (report.matched + report.themeOverrides > MAX_MATCHES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "字体匹配数量过大");
        }
    }

    /** 预览按实际写出的属性计数，不返回文档正文。@author WangYunL */
    public static final class Report {
        public final String revision;
        public final Map<WordFontInventory.Source, Integer> sources = new EnumMap<>(WordFontInventory.Source.class);
        public int matched;
        public int themeOverrides;

        private Report(String revision) {
            this.revision = revision;
        }
    }
}
