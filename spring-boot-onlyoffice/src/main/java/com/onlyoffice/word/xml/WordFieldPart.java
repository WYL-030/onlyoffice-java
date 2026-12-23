package com.onlyoffice.word.xml;

import com.onlyoffice.word.comparison.MarkedDocxPair;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** 读取简单域与由多个游程或段落组成的复合域，按真实段落记录位置。@author WangYunL */
public final class WordFieldPart {
    private static final String SIMPLE = "fldSimple";
    private static final String CHARACTER = "fldChar";
    private static final String INSTRUCTION = "instrText";
    private static final String NESTED_TOKEN = " " + WordFieldInstruction.NESTED_LABEL + " ";
    private static final int MAX_FIELDS = 20000;
    private static final int MAX_DEPTH = 128;
    private final List<WordFieldInstruction> complete = new ArrayList<>();
    private int sequence;

    public static List<WordFieldInstruction> read(WordMarkPart part) {
        Document xml = part.document();
        if (xml == null) {
            return Collections.emptyList();
        }
        String ns = xml.getDocumentElement().getNamespaceURI();
        if (xml.getElementsByTagNameNS(ns, SIMPLE).getLength() == 0
            && xml.getElementsByTagNameNS(ns, CHARACTER).getLength() == 0) {
            return Collections.emptyList();
        }
        WordFieldPart scanner = new WordFieldPart();
        Map<Node, Deque<Frame>> stories = new IdentityHashMap<>();
        for (int index = 0; index < part.paragraphCount(); index++) {
            Element paragraph = part.paragraphElement(index);
            Node story = storyOf(paragraph, xml);
            Cursor cursor = new Cursor(index, stories.computeIfAbsent(story, value -> new ArrayDeque<>()));
            scanner.scanChildren(paragraph, cursor);
        }
        scanner.complete.sort(Comparator.comparingInt(field -> field.order));
        return scanner.complete;
    }

    /** 页眉、脚注、文本框各自消费域边界，避免跨越独立文本故事串接。@author WangYunL */
    private static Node storyOf(Element paragraph, Document root) {
        for (Node node = paragraph.getParentNode(); node instanceof Element; node = node.getParentNode()) {
            switch (WordMarkPart.wordName(node)) {
                case "footnote":
                case "endnote":
                case "txbxContent":
                    return node;
                default:
                    break;
            }
        }
        return root;
    }

    private void scanChildren(Element element, Cursor cursor) {
        for (Node child = element.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child instanceof Element) {
                scan((Element) child, cursor);
            }
        }
    }

    private void scan(Element element, Cursor cursor) {
        switch (WordMarkPart.wordName(element)) {
            case "p":
            case "txbxContent":
            case "del":
            case "moveFrom":
                return;
            case SIMPLE:
                Frame simple = begin(element, cursor, true);
                scanChildren(element, cursor);
                finishSimple(cursor, simple);
                return;
            case "r":
                scanRun(element, cursor);
                return;
            default:
                scanChildren(element, cursor);
        }
    }

    private void scanRun(Element run, Cursor cursor) {
        for (Node child = run.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (!(child instanceof Element)) {
                continue;
            }
            String name = WordMarkPart.wordName(child);
            if (CHARACTER.equals(name)) {
                marker((Element) child, cursor);
            } else if (INSTRUCTION.equals(name)) {
                Frame frame = cursor.frames.peek();
                if (frame != null && !frame.result) {
                    frame.code.append(child.getTextContent());
                }
            } else {
                String text = WordMarkPart.childText(child);
                if (text != null) {
                    cursor.offset += text.length();
                } else {
                    scan((Element) child, cursor);
                }
            }
        }
    }

    private void marker(Element item, Cursor cursor) {
        Frame frame = cursor.frames.peek();
        switch (WordFormattingValues.attribute(item, "fldCharType")) {
            case "begin":
                begin(item, cursor, false);
                break;
            case "separate":
                if (frame != null && !frame.simple) {
                    frame.result = true;
                }
                break;
            case "end":
                if (frame != null && !frame.simple) {
                    finish(cursor);
                }
                break;
            default:
                break;
        }
    }

    private Frame begin(Element element, Cursor cursor, boolean simple) {
        if (++sequence > MAX_FIELDS || cursor.frames.size() >= MAX_DEPTH) {
            throw MarkedDocxPair.tooLarge();
        }
        Frame frame = new Frame(sequence, cursor, element, simple);
        cursor.frames.push(frame);
        return frame;
    }

    private void finishSimple(Cursor cursor, Frame simple) {
        // 简单域内部残缺的复合域在结束容器时弃用。@author WangYunL
        while (cursor.frames.peek() != simple) {
            cursor.frames.pop();
        }
        finish(cursor);
    }

    private void finish(Cursor cursor) {
        Frame frame = cursor.frames.pop();
        WordFieldInstruction field = new WordFieldInstruction(frame.order, frame.paragraph, frame.offset, frame.depth,
            frame.code.toString(), frame.locked, frame.dirty);
        if (field.isEmpty()) {
            return;
        }
        Frame parent = cursor.frames.peek();
        List<WordFieldInstruction> target = parent == null ? complete : parent.children;
        target.add(field);
        target.addAll(frame.children);
        if (parent != null && !parent.result) {
            parent.code.append(NESTED_TOKEN);
        }
    }

    /** 坐标沿用可见文字投影，未闭合的复杂域和其中的子域不进入清单。@author WangYunL */
    private static final class Frame {
        final int order;
        final int paragraph;
        final int offset;
        final int depth;
        final boolean simple;
        final boolean locked;
        final boolean dirty;
        final StringBuilder code;
        final List<WordFieldInstruction> children = new ArrayList<>();
        boolean result;

        Frame(int order, Cursor cursor, Element element, boolean simple) {
            this.order = order;
            paragraph = cursor.paragraph;
            offset = cursor.offset;
            depth = cursor.frames.size();
            this.simple = simple;
            locked = flag(element, "fldLock");
            dirty = flag(element, "dirty");
            code = new StringBuilder(simple ? WordFormattingValues.attribute(element, "instr") : "");
            result = simple;
        }

        private static boolean flag(Element element, String attribute) {
            String value = WordFormattingValues.attribute(element, attribute);
            return "1".equals(value) || "on".equalsIgnoreCase(value) || Boolean.parseBoolean(value);
        }
    }

    /** 复合域栈可沿同一故事跨段，当前段可见偏移重新从零起算。@author WangYunL */
    private static final class Cursor {
        final int paragraph;
        final Deque<Frame> frames;
        int offset;

        Cursor(int paragraph, Deque<Frame> frames) {
            this.paragraph = paragraph;
            this.frames = frames;
        }
    }
}
