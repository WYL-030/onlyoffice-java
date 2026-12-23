package com.onlyoffice.word.xml;

import com.onlyoffice.word.comparison.MarkedDocxPair;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;

/** 建立可见段落文本与真实 Word 文字游程之间的 UTF-16 偏移映射。@author WangYunL */
public final class WordMarkPart {
    public static final String WORD = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    public static final String STRICT_WORD = "http://purl.oclc.org/ooxml/wordprocessingml/main";
    private static final String DELETION = "del";
    private static final String MOVE_FROM = "moveFrom";
    private static final String ROW = "tr";
    private static final String PARAGRAPH = "p";
    private static final String RUN = "r";
    private static final String PARAGRAPH_PROPERTIES = "pPr";
    private static final String SECTION_PROPERTIES = "sectPr";
    private static final String BREAK = "br";
    private static final String PAGE = "page";
    private static final String COLUMN = "column";
    private static final int MAX_DEPTH = 128;
    private static final int MAX_ELEMENTS = 250000;
    private static final int MAX_PARAGRAPHS = 20000;
    private static final int MAX_CHARACTERS = 1000000;
    private static final int MAX_NEW_RUNS = 50000;
    private final Document document;
    private final List<Paragraph> paragraphs = new ArrayList<>();
    private final List<Integer> groups = new ArrayList<>();
    private final WordCommentAnchors commentAnchors = new WordCommentAnchors();
    private Element lastGroup;
    private int groupNumber;
    private int elements;
    private int characters;

    public WordMarkPart(Document document) {
        this.document = document;
        if (document != null) {
            collect(document.getDocumentElement(), null, null, 0);
        }
    }

    public Document document() {
        return document;
    }

    /** 定位书签必须放在与标色共享偏移索引的实际段落内。@author WangYunL */
    public Element paragraphElement(int index) {
        return paragraphs.get(index).element;
    }

    /** 查找可在正文中独立定位的段落，排除表格和文本框中的嵌套段落。@author WangYunL */
    public boolean ordinaryBodyParagraph(int index) {
        for (Node parent = paragraphElement(index).getParentNode(); parent instanceof Element; parent = parent.getParentNode()) {
            switch (wordName(parent)) {
                case "tbl":
                case "p":
                case "txbxContent":
                    return false;
                case "body":
                    return true;
                default:
                    break;
            }
        }
        return false;
    }

    /** 页面设置按实际段落范围关联各节。@author WangYunL */
    public int paragraphCount() {
        return paragraphs.size();
    }

    /** 格式比较沿用已投影的文字游程，拆分方式不同仍可按连续字符比较。@author WangYunL */
    public List<WordMarkRun> paragraphRuns(int index) {
        return paragraphs.get(index).runs;
    }

    /** 分页和分栏与普通换行共用投影字符，筛选时保留其布局意义。@author WangYunL */
    public boolean hasLayoutBreak(int index, int start, int end) {
        BitSet breaks = paragraphs.get(index).layoutBreaks;
        int offset = breaks == null ? -1 : breaks.nextSetBit(start);
        return offset >= 0 && offset < end;
    }

    /** 节属性位于上一节的结束段落中；页眉或页脚无法直接定位时回到所属节的正文起点。@author WangYunL */
    public List<Integer> sectionStarts() {
        List<Integer> starts = new ArrayList<>();
        if (!paragraphs.isEmpty()) {
            starts.add(0);
        }
        for (int i = 0; i + 1 < paragraphs.size(); i++) {
            Element paragraph = paragraphElement(i);
            Node props = directChild(paragraph, PARAGRAPH_PROPERTIES);
            if (props != null && directChild(props, SECTION_PROPERTIES) != null) {
                starts.add(i + 1);
            }
        }
        return starts;
    }

    private static Node directChild(Node parent, String name) {
        for (Node child = parent.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (name.equals(wordName(child))) {
                return child;
            }
        }
        return null;
    }

    public List<Integer> groups() {
        return groups;
    }

    /** 批注使用同一可见文字坐标，避免重扫已拆分或插入书签的游程。@author WangYunL */
    public WordCommentAnchors commentAnchors() {
        return commentAnchors;
    }

    public List<String> texts() {
        List<String> result = new ArrayList<>(paragraphs.size());
        for (Paragraph paragraph : paragraphs) {
            result.add(paragraph.text.toString());
        }
        return result;
    }

    public boolean apply(List<BitSet> marks, List<BitSet> formatting, boolean original) {
        int newRuns = 0;
        for (int i = 0; i < paragraphs.size(); i++) {
            BitSet bits = marks.get(i);
            BitSet format = formatting.get(i);
            int next = nextMark(bits, format, 0);
            if (next < 0) {
                continue;
            }
            for (WordMarkRun run : paragraphs.get(i).runs) {
                if (next < run.end()) {
                    newRuns += run.mark(bits, format, original, MAX_NEW_RUNS - newRuns);
                    next = nextMark(bits, format, run.end());
                    if (next < 0) {
                        break;
                    }
                }
            }
        }
        return newRuns != 0;
    }

    private static int nextMark(BitSet text, BitSet format, int offset) {
        int a = text.nextSetBit(offset);
        int b = format.nextSetBit(offset);
        if (a < 0) {
            return b;
        }
        return b < 0 ? a : Math.min(a, b);
    }

    private void collect(Element element, Paragraph paragraph, Element tableRow, int depth) {
        if (depth > MAX_DEPTH || ++elements > MAX_ELEMENTS) {
            throw MarkedDocxPair.tooLarge();
        }
        String name = wordName(element);
        if (DELETION.equals(name) || MOVE_FROM.equals(name)) {
            // 比较原文件当前可见文字，保留源文件已有的审阅 XML。@author WangYunL
            return;
        }
        if (ROW.equals(name)) {
            tableRow = element;
        } else if (PARAGRAPH.equals(name)) {
            paragraph = addParagraph(element, tableRow == null ? element : tableRow);
        } else if (RUN.equals(name) && paragraph != null) {
            addRun(paragraph, element);
        } else if (paragraph != null) {
            commentAnchors.capture(name, element, paragraph.index, paragraph.text.length());
        }
        for (Node child = element.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child.getNodeType() == Node.ELEMENT_NODE) {
                collect((Element) child, paragraph, tableRow, depth + 1);
            }
        }
    }

    private Paragraph addParagraph(Element element, Element group) {
        if (paragraphs.size() >= MAX_PARAGRAPHS) {
            throw MarkedDocxPair.tooLarge();
        }
        if (group != lastGroup) {
            groupNumber++;
            lastGroup = group;
        }
        Paragraph paragraph = new Paragraph(element, paragraphs.size());
        paragraphs.add(paragraph);
        groups.add(groupNumber);
        return paragraph;
    }

    private void addRun(Paragraph paragraph, Element element) {
        int start = paragraph.text.length();
        for (Node child = element.getFirstChild(); child != null; child = child.getNextSibling()) {
            String value = childText(child);
            if (value != null) {
                if (BREAK.equals(wordName(child))) {
                    String type = WordFormattingValues.attribute((Element) child, "type");
                    if (PAGE.equals(type) || COLUMN.equals(type)) {
                        if (paragraph.layoutBreaks == null) {
                            paragraph.layoutBreaks = new BitSet();
                        }
                        paragraph.layoutBreaks.set(paragraph.text.length());
                    }
                }
                paragraph.text.append(value);
            }
        }
        int end = paragraph.text.length();
        if (end > start) {
            characters += end - start;
            if (characters > MAX_CHARACTERS) {
                throw MarkedDocxPair.tooLarge();
            }
            paragraph.runs.add(new WordMarkRun(element, start, end));
        }
    }

    public static String wordName(Node node) {
        String namespace = node.getNamespaceURI();
        return WORD.equals(namespace) || STRICT_WORD.equals(namespace) ? node.getLocalName() : "";
    }

    /** 仅文字及可见间隔参与比较；字段代码、绘图和字体配置按原样写回。@author WangYunL */
    public static String childText(Node node) {
        switch (wordName(node)) {
            case "t":
                return node.getTextContent();
            case "tab":
            case "ptab":
                return "\t";
            case "br":
            case "cr":
                return "\n";
            case "softHyphen":
                return "\u00ad";
            case "noBreakHyphen":
                return "\u2011";
            default:
                return null;
        }
    }

    /** 一个逻辑段落可跨多个样式游程、超链接和域结果。@author WangYunL */
    private static final class Paragraph {
        final Element element;
        final int index;
        final StringBuilder text = new StringBuilder();
        BitSet layoutBreaks;
        final List<WordMarkRun> runs = new ArrayList<>();

        Paragraph(Element element, int index) {
            this.element = element;
            this.index = index;
        }
    }
}
