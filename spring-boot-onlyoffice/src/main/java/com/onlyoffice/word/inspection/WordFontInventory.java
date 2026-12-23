package com.onlyoffice.word.inspection;

import com.onlyoffice.word.xml.WordFormattingValues;
import com.onlyoffice.word.xml.WordMarkPart;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** 按来源汇总 DOCX 保存的字体名称与主题引用。@author WangYunL */
public final class WordFontInventory {
    private static final int MAX_DEPTH = 128;
    private static final int MAX_FONTS = 1000;
    private static final int MAX_NAME_LENGTH = 250;
    private static final int MAX_DECLARATIONS = 200000;
    private static final String DRAWING = "http://schemas.openxmlformats.org/drawingml/2006/main";
    private static final String STRICT_DRAWING = "http://purl.oclc.org/ooxml/drawingml/main";
    private static final String RUN_FONTS = "rFonts";
    private static final String SYMBOL = "sym";
    private static final String FONT = "font";
    public static final String[] RUN_NAMES = {"ascii", "hAnsi", "eastAsia", "cs"};
    private static final String[] RUN_THEMES = {"asciiTheme", "hAnsiTheme", "eastAsiaTheme", "cstheme", "csTheme"};
    private static final Set<String> DRAWING_NAMES = new HashSet<>(Arrays.asList("latin", "ea", "cs", "sym"));
    private static final Set<String> HISTORY = new HashSet<>(Arrays.asList("del", "moveFrom", "rPrChange", "pPrChange"));
    private static final Set<String> EMBEDS = new HashSet<>(Arrays.asList("embedRegular", "embedBold", "embedItalic", "embedBoldItalic"));
    private final Map<String, Entry> entries = new LinkedHashMap<>(64);
    private int declarations;

    void append(Document part, Source source) {
        visit(part, element -> scan(element, source));
    }

    List<Entry> entries() {
        List<Entry> result = new ArrayList<>(entries.values());
        result.sort(Comparator.comparing((Entry entry) -> entry.name, String.CASE_INSENSITIVE_ORDER)
            .thenComparing(entry -> entry.themeReference));
        return result;
    }

    /** 读取清单和字体替换使用同一份可编辑内容的历史修订排除规则。@author WangYunL */
    public static void visit(Document document, Consumer<Element> visitor) {
        if (document != null) {
            visit(document.getDocumentElement(), 0, visitor);
        }
    }

    private static void visit(Element element, int depth, Consumer<Element> visitor) {
        if (depth > MAX_DEPTH) {
            throw tooLarge();
        }
        if (HISTORY.contains(WordMarkPart.wordName(element))) {
            return;
        }
        visitor.accept(element);
        for (Node child = element.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child instanceof Element) {
                visit((Element) child, depth + 1, visitor);
            }
        }
    }

    private void scan(Element element, Source source) {
        String wordName = WordMarkPart.wordName(element);
        if (RUN_FONTS.equals(wordName)) {
            for (String field : RUN_NAMES) {
                declare(WordFormattingValues.attribute(element, field), source, false, false);
            }
            for (String field : RUN_THEMES) {
                declare(WordFormattingValues.attribute(element, field), source, true, false);
            }
        } else if (SYMBOL.equals(wordName)) {
            declare(WordFormattingValues.attribute(element, FONT), source, false, false);
        } else if (source == Source.FONT_TABLE && FONT.equals(wordName)) {
            declare(WordFormattingValues.attribute(element, "name"), source, false, embeds(element));
        } else {
            drawing(element, source);
        }
    }

    public static boolean drawingElement(Element element) {
        String namespace = element.getNamespaceURI();
        return DRAWING.equals(namespace) || STRICT_DRAWING.equals(namespace);
    }

    private void drawing(Element element, Source source) {
        if (!drawingElement(element)) {
            return;
        }
        String kind = element.getLocalName();
        boolean typeface = DRAWING_NAMES.contains(kind) || (source == Source.THEME && FONT.equals(kind));
        if (typeface) {
            String value = element.getAttribute("typeface");
            declare(value, source, value.startsWith("+mj-") || value.startsWith("+mn-"), false);
        }
    }

    private static boolean embeds(Element element) {
        for (Node child = element.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (EMBEDS.contains(WordMarkPart.wordName(child))) {
                return true;
            }
        }
        return false;
    }

    private void declare(String text, Source source, boolean reference, boolean embedded) {
        String name = text.trim();
        if (name.isEmpty()) {
            return;
        }
        if (name.length() > MAX_NAME_LENGTH || ++declarations > MAX_DECLARATIONS) {
            throw tooLarge();
        }
        String key = (reference ? "theme:" : "font:") + name.toLowerCase(Locale.ROOT);
        Entry entry = entries.computeIfAbsent(key, ignored -> new Entry(name, reference));
        if (entries.size() > MAX_FONTS) {
            throw tooLarge();
        }
        entry.sources.merge(source, 1, Integer::sum);
        entry.declarations++;
        entry.embedded |= embedded;
    }

    private static ResponseStatusException tooLarge() {
        return new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "字体声明超过检查上限，请缩小文档范围");
    }

    /** 声明来源的稳定接口名称。@author WangYunL */
    public enum Source {
        /** 正文、表格及图形中的字体。 */
        BODY,
        /** 实际节引用的页眉页脚。 */
        HEADER_FOOTER,
        /** 脚注、尾注中的字体。 */
        NOTES,
        /** 样式及文档默认配置。 */
        STYLES,
        /** 项目符号和编号定义。 */
        NUMBERING,
        /** 文档字体表。 */
        FONT_TABLE,
        /** 主题首选字体和备选字体。 */
        THEME
    }

    /** 声明数量按属性计数，嵌入状态仅反映保存的嵌入声明。@author WangYunL */
    static final class Entry {
        public final String name;
        public final boolean themeReference;
        public final Map<Source, Integer> sources = new EnumMap<>(Source.class);
        public int declarations;
        public boolean embedded;

        private Entry(String name, boolean themeReference) {
            this.name = name;
            this.themeReference = themeReference;
        }
    }
}
