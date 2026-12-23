package com.onlyoffice.word.comparison;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.onlyoffice.word.xml.WordMarkPart;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** 从原始故事 XML 收集控件，记录行内偏移和块级控件的首个实际段落。@author WangYunL */
public final class WordContentControlPart {
    private static final String SDT = "sdt";
    private static final String MISSING = "";
    private static final String TABLE = "tbl";
    private static final String ROW = "tr";
    private static final String CELL = "tc";
    private static final int ABSENT = -1;
    private static final int MAX_CONTROLS = 20000;
    private final Map<Element, Integer> indexes = new IdentityHashMap<>();
    private final Deque<Control> parents = new ArrayDeque<>();
    private final List<Control> controls = new ArrayList<>();
    private final int paragraphCount;
    private int previousParagraph = ABSENT;

    private WordContentControlPart(WordMarkPart part) {
        paragraphCount = part.paragraphCount();
        for (int i = 0; i < paragraphCount; i++) {
            indexes.put(part.paragraphElement(i), i);
        }
    }

    public static List<Control> read(WordMarkPart part) {
        Document root = part.document();
        if (root == null || root.getElementsByTagNameNS(root.getDocumentElement().getNamespaceURI(), SDT).getLength() == 0) {
            return Collections.emptyList();
        }
        WordContentControlPart reader = new WordContentControlPart(part);
        reader.visit(root.getDocumentElement(), null);
        return reader.controls;
    }

    private void visit(Element element, Position position) {
        switch (WordMarkPart.wordName(element)) {
            case "del":
            case "moveFrom":
                return;
            case "p":
                enterParagraph(element);
                return;
            case SDT:
                enterControl(element, position);
                return;
            case "r":
                readRun(element, position);
                return;
            case "txbxContent":
                children(element, null);
                return;
            default:
                children(element, position);
                break;
        }
    }

    private void enterParagraph(Element element) {
        Integer number = indexes.get(element);
        if (number == null) {
            return;
        }
        previousParagraph = number;
        Position position = new Position(number);
        for (Control control : parents) {
            if (control.paragraph < 0) {
                control.paragraph = number;
                control.offset = 0;
            }
        }
        children(element, position);
    }

    private void enterControl(Element element, Position position) {
        if (controls.size() >= MAX_CONTROLS) {
            throw MarkedDocxPair.tooLarge();
        }
        Element content = child(element, "sdtContent");
        Element properties = child(element, "sdtPr");
        // 使用真实包装级别，表格行和单元格控件也属于独立对象。@author WangYunL
        String level = level(element, content, position);
        Control control = new Control(new WordContentControlSettings(properties, level), parents.size(), position);
        controls.add(control);
        parents.push(control);
        if (content != null) {
            children(content, position);
        }
        parents.pop();
        if (control.paragraph < 0 && paragraphCount > 0) {
            control.paragraph = Math.max(0, previousParagraph);
        }
    }

    private void readRun(Element run, Position position) {
        for (Node node = run.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (position != null) {
                String text = WordMarkPart.childText(node);
                if (text != null) {
                    position.offset += text.length();
                }
            }
            if (node instanceof Element) {
                visit((Element) node, position);
            }
        }
    }

    private void children(Element root, Position position) {
        for (Node node = root.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element) {
                visit((Element) node, position);
            }
        }
    }

    private static String level(Element control, Element content, Position position) {
        String parent = control.getParentNode() == null ? MISSING : WordMarkPart.wordName(control.getParentNode());
        if (TABLE.equals(parent) || child(content, ROW) != null) {
            return "表格行";
        }
        if (ROW.equals(parent) || child(content, CELL) != null) {
            return "表格单元格";
        }
        return position == null ? "块级" : "行内";
    }

    private static Element child(Element root, String name) {
        for (Node node = root == null ? null : root.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (name.equals(WordMarkPart.wordName(node))) {
                return (Element) node;
            }
        }
        return null;
    }

    /** 每个控件单独保存配置和定位，嵌套内容不重复计入父控件的配置。@author WangYunL */
    public static final class Control {
        /** 内容控件的原始设置，仅供内部处理，不写入 JSON。@author WangYunL 2026-12-23 */
        @JsonIgnore
        public final WordContentControlSettings settings;
        final int depth;
        int paragraph;
        int offset;

        /**
         * 读取内容控件所在的段落序号。
         *
         * @return 从零开始的段落序号，缺失时返回 ABSENT
         * @author WangYunL
         * @since 2026-12-23
         */
        public int paragraph() {
            return paragraph;
        }

        /**
         * 读取内容控件的段内位置。
         *
         * @return 段内偏移量，缺失时返回 ABSENT
         * @author WangYunL
         * @since 2026-12-23
         */
        public int offset() {
            return offset;
        }

        Control(WordContentControlSettings settings, int depth, Position position) {
            this.settings = settings;
            this.depth = depth;
            paragraph = position == null ? ABSENT : position.paragraph;
            offset = position == null ? ABSENT : position.offset;
        }
    }

    /** 复用 Word 可见游程计算段内位置。@author WangYunL */
    private static final class Position {
        final int paragraph;
        int offset;

        Position(int paragraph) {
            this.paragraph = paragraph;
        }
    }
}
