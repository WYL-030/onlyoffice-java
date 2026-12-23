package com.onlyoffice.word.copy;

import com.onlyoffice.word.comparison.MarkedDocxPair;
import com.onlyoffice.word.inspection.WordLinkInventory;
import com.onlyoffice.word.xml.WordFormattingValues;
import com.onlyoffice.word.xml.WordMarkPart;

import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/** 取消静态外部超链接域，保留域结果中的原游程及内层元素。@author WangYunL */
final class WordExternalLinkFields {
    private static final int MAX_DEPTH = 128;
    private final List<Edit> completed = new ArrayList<>();

    static int unlink(Element story) {
        WordExternalLinkFields operation = new WordExternalLinkFields();
        operation.children(story, new ArrayDeque<>(), 0);
        operation.completed.forEach(Edit::apply);
        return operation.completed.size();
    }

    private void children(Element owner, Deque<Frame> stack, int depth) {
        if (depth > MAX_DEPTH || stack.size() > MAX_DEPTH) {
            throw MarkedDocxPair.tooLarge();
        }
        for (Node node = owner.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element) {
                visit((Element) node, stack, depth + 1);
            }
        }
    }

    private void visit(Element child, Deque<Frame> stack, int depth) {
        switch (WordMarkPart.wordName(child)) {
            case "txbxContent":
            case "footnote":
            case "endnote":
            case "comment":
            case "del":
            case "moveFrom":
                children(child, new ArrayDeque<>(), depth);
                break;
            case "fldSimple":
                begin(child, stack, true);
                Frame simple = stack.peek();
                children(child, stack, depth);
                while (stack.peek() != simple) {
                    stack.pop();
                }
                finish(stack);
                break;
            case "fldChar":
                control(child, stack);
                break;
            case "instrText":
            case "delInstrText":
                Frame frame = stack.peek();
                if (frame != null && !frame.result) {
                    frame.instruction.append(child.getTextContent());
                    frame.markers.add(child);
                }
                break;
            default:
                children(child, stack, depth);
        }
    }

    private void control(Element element, Deque<Frame> stack) {
        Frame current = stack.peek();
        switch (WordFormattingValues.attribute(element, "fldCharType")) {
            case "begin":
                begin(element, stack, false);
                break;
            case "separate":
                if (current != null && !current.simple) {
                    current.result = true;
                    current.markers.add(element);
                }
                break;
            case "end":
                if (current != null && !current.simple) {
                    current.markers.add(element);
                    finish(stack);
                }
                break;
            default:
                break;
        }
    }

    private static void begin(Element element, Deque<Frame> stack, boolean simple) {
        Frame current = stack.peek();
        boolean inInstruction = current != null && (!current.result || current.inInstruction);
        if (current != null && !current.result) {
            current.nestedCode = true;
        }
        stack.push(new Frame(element, simple, inInstruction));
    }

    private void finish(Deque<Frame> stack) {
        Frame finished = stack.pop();
        Frame parent = stack.peek();
        List<Edit> target = parent == null ? completed : parent.edits;
        target.addAll(finished.edits);
        boolean safe = finished.result && !finished.inInstruction && !finished.nestedCode;
        if (safe && WordLinkInventory.externalField(finished.instruction.toString())) {
            target.add(new Edit(finished.simple ? finished.first : null, finished.markers));
        }
    }

    static void unwrap(Element element) {
        Node owner = element.getParentNode();
        while (element.hasChildNodes()) {
            owner.insertBefore(element.getFirstChild(), element);
        }
        owner.removeChild(element);
    }

    /** 仅在域边界完整时把指令游程节点纳入改写候选。@author WangYunL */
    private static final class Frame {
        final Element first;
        final boolean simple;
        final boolean inInstruction;
        final StringBuilder instruction = new StringBuilder();
        final List<Node> markers = new ArrayList<>();
        final List<Edit> edits = new ArrayList<>();
        boolean result;
        boolean nestedCode;

        Frame(Element element, boolean simple, boolean inInstruction) {
            this.first = element;
            this.simple = simple;
            this.inInstruction = inInstruction;
            if (simple) {
                result = true;
                instruction.append(WordFormattingValues.attribute(element, "instr"));
            } else {
                markers.add(element);
            }
        }
    }

    /** 简单域拆去外壳，复合域仅移除指令和控制节点。@author WangYunL */
    private static final class Edit {
        final Element wrapper;
        final List<Node> markers;

        Edit(Element wrapper, List<Node> markers) {
            this.wrapper = wrapper;
            this.markers = markers;
        }

        void apply() {
            if (wrapper != null) {
                unwrap(wrapper);
            } else {
                markers.forEach(marker -> marker.getParentNode().removeChild(marker));
            }
        }
    }
}
