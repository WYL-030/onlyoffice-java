package com.onlyoffice.word.xml;

import com.onlyoffice.word.comparison.MarkedDocxPair;

import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import javax.xml.XMLConstants;

/** 在原父节点内拆分 Word 文字游程；绘图、域标记及其他非文字内容只移动一次。@author WangYunL */
public final class WordMarkRun {
    private static final String RUN_PROPERTIES = "rPr";
    private static final String COLOR = "color";
    private static final String HIGHLIGHT = "highlight";
    private static final String VALUE = "val";
    private static final String RED = "C00000";
    private static final String GREEN = "008050";
    private static final String WORD_2010 = "http://schemas.microsoft.com/office/word/2010/wordml";
    private static final List<String> PROPERTY_ORDER = Arrays.asList("rStyle", "rFonts", "b", "bCs", "i",
        "iCs", "caps", "smallCaps", "strike", "dstrike", "outline", "shadow", "emboss", "imprint", "noProof",
        "snapToGrid", "vanish", "webHidden", COLOR, "spacing", "w", "kern", "position", "sz", "szCs",
        HIGHLIGHT, "u", "effect", "bdr", "shd", "fitText", "vertAlign", "rtl", "cs", "em", "lang",
        "eastAsianLayout", "specVanish", "oMath", "rPrChange");
    private final Element source;
    private final int start;
    private final int end;

    WordMarkRun(Element source, int start, int end) {
        this.source = source;
        this.start = start;
        this.end = end;
    }

    public int end() {
        return end;
    }

    /** 格式读取发生在标记拆分之前，只使用源游程的样式定义。@author WangYunL */
    public Element element() {
        return source;
    }

    public int start() {
        return start;
    }

    int mark(BitSet bits, BitSet formatting, boolean original, int budget) {
        Pieces pieces = new Pieces(source, original, budget);
        int offset = start;
        for (Node node = source.getFirstChild(); node != null;) {
            Node next = node.getNextSibling();
            String text = WordMarkPart.childText(node);
            if (text == null) {
                if (node != pieces.properties) {
                    pieces.append(node, Mark.NONE);
                }
            } else {
                appendText(pieces, node, text, bits, formatting, offset);
                offset += text.length();
            }
            node = next;
        }
        source.getParentNode().removeChild(source);
        return pieces.used;
    }

    private static void appendText(Pieces pieces, Node node, String text, BitSet bits, BitSet formatting, int offset) {
        int length = text.length();
        if (length == 0) {
            pieces.append(node, Mark.NONE);
            return;
        }
        int pos = 0;
        while (pos < length) {
            int absolute = offset + pos;
            Mark mark = bits.get(absolute) ? Mark.TEXT : formatting.get(absolute) ? Mark.FORMAT : Mark.NONE;
            int next = Math.min(boundary(bits, absolute), boundary(formatting, absolute));
            int limit = Math.min(length, next - offset);
            if (pos == 0 && limit == length) {
                pieces.append(node, mark);
            } else {
                Element slice = (Element) node.cloneNode(false);
                slice.setTextContent(text.substring(pos, limit));
                // 新片段的开头或结尾可能正好落在空格上。@author WangYunL
                slice.setAttributeNS(XMLConstants.XML_NS_URI, "xml:space", "preserve");
                pieces.append(slice, mark);
            }
            pos = limit;
        }
    }

    private static int boundary(BitSet bits, int offset) {
        int next = bits.get(offset) ? bits.nextClearBit(offset) : bits.nextSetBit(offset);
        return next < 0 ? Integer.MAX_VALUE : next;
    }

    /** 文字修订优先于格式底色，共用现有的游程拆分过程。@author WangYunL */
    private enum Mark {
        /** 沿用源格式。 */
        NONE,
        /** 文字增删的红色或绿色标记。 */
        TEXT,
        /** 相同文字的格式变化底色。 */
        FORMAT
    }

    /** 连续相同修订态共享一个游程，只有发生标记的片段覆盖字体颜色和线型。@author WangYunL */
    private static final class Pieces {
        final Element run;
        final Element properties;
        final boolean original;
        final int budget;
        final int cost;
        Element current;
        Mark marked;
        int used;

        Pieces(Element run, boolean original, int budget) {
            this.run = run;
            this.original = original;
            this.budget = budget;
            this.properties = child(run, RUN_PROPERTIES);
            this.cost = properties == null ? 1 : 1 + properties.getElementsByTagName("*").getLength();
        }

        void append(Node content, Mark change) {
            if (current == null || marked != change) {
                used += cost;
                if (used > budget) {
                    throw MarkedDocxPair.tooLarge();
                }
                current = (Element) run.cloneNode(false);
                run.getParentNode().insertBefore(current, run);
                Element props = properties == null ? null : (Element) properties.cloneNode(true);
                if (props != null) {
                    current.appendChild(props);
                }
                if (change != Mark.NONE) {
                    if (props == null) {
                        props = make(current, RUN_PROPERTIES);
                        current.appendChild(props);
                    }
                    if (change == Mark.TEXT) {
                        markProperties(props, original);
                    } else if (child(props, HIGHLIGHT) == null) {
                        setWord(property(props, HIGHLIGHT), VALUE, "yellow");
                    }
                }
                marked = change;
            }
            current.appendChild(content);
        }
    }

    private static void markProperties(Element props, boolean original) {
        String color = original ? RED : GREEN;
        Element ink = property(props, COLOR);
        removeTheme(ink);
        setWord(ink, VALUE, color);
        // Office 2010 渐变填充优先于基本字体色，只在比较标记片段移除覆盖。@author WangYunL
        for (Node item = props.getFirstChild(); item != null;) {
            Node next = item.getNextSibling();
            if (WORD_2010.equals(item.getNamespaceURI()) && "textFill".equals(item.getLocalName())) {
                props.removeChild(item);
            }
            item = next;
        }
        if (original) {
            setWord(property(props, "strike"), VALUE, "true");
            Element doubleStrike = child(props, "dstrike");
            if (doubleStrike != null) {
                setWord(doubleStrike, VALUE, "false");
            }
        } else {
            Element underline = property(props, "u");
            removeTheme(underline);
            setWord(underline, VALUE, "single");
            setWord(underline, COLOR, color);
        }
    }

    private static void removeTheme(Element property) {
        String ns = property.getNamespaceURI();
        property.removeAttributeNS(ns, "themeColor");
        property.removeAttributeNS(ns, "themeTint");
        property.removeAttributeNS(ns, "themeShade");
    }

    private static Element property(Element parent, String name) {
        Element found = child(parent, name);
        if (found != null) {
            return found;
        }
        int order = PROPERTY_ORDER.indexOf(name);
        Element element = make(parent, name);
        for (Node item = parent.getFirstChild(); item != null; item = item.getNextSibling()) {
            if (PROPERTY_ORDER.indexOf(WordMarkPart.wordName(item)) > order) {
                parent.insertBefore(element, item);
                return element;
            }
        }
        parent.appendChild(element);
        return element;
    }

    private static Element make(Element parent, String name) {
        String prefix = parent.getPrefix();
        return parent.getOwnerDocument().createElementNS(parent.getNamespaceURI(),
            prefix == null ? name : prefix + ":" + name);
    }

    private static void setWord(Element element, String name, String value) {
        String prefix = element.getPrefix();
        element.setAttributeNS(element.getNamespaceURI(), (prefix == null ? "w" : prefix) + ":" + name, value);
    }

    private static Element child(Element parent, String name) {
        for (Node item = parent.getFirstChild(); item != null; item = item.getNextSibling()) {
            if (name.equals(WordMarkPart.wordName(item))) {
                return (Element) item;
            }
        }
        return null;
    }
}
