package com.onlyoffice.word.copy;

import com.onlyoffice.word.xml.WordFormattingValues;
import com.onlyoffice.word.xml.WordMarkPart;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.util.ArrayList;
import java.util.List;

/** 扫描正文和普通表格单元格，保护域、嵌入故事、控件和审阅标记。@author WangYunL */
public final class WordLiteralParagraphs {
    private static final int MAX_MATCHES = 2000;
    private static final int MAX_PREVIEW = 40;
    private static final int CONTEXT = 28;
    private static final String RUN = "r";
    private static final String FIELD = "fldChar";

    private WordLiteralParagraphs() {
    }

    static Report scan(Document document, String revision, WordLiteralReplacement replacement, boolean apply) {
        Report report = new Report(revision);
        String ns = document.getDocumentElement().getNamespaceURI();
        NodeList paragraphs = document.getElementsByTagNameNS(ns, "p");
        int fieldDepth = 0;
        for (int index = 0; index < paragraphs.getLength(); index++) {
            Element paragraph = (Element) paragraphs.item(index);
            if (inTextBox(paragraph)) {
                continue;
            }
            NodeList markers = paragraph.getElementsByTagNameNS(ns, FIELD);
            if (fieldDepth == 0 && markers.getLength() == 0 && eligible(paragraph)) {
                inspect(paragraph, index + 1, replacement, report, apply);
            }
            fieldDepth = fieldDepthAfter(paragraph, markers, fieldDepth);
        }
        return report;
    }

    private static boolean inTextBox(Node node) {
        for (Node parent = node.getParentNode(); parent instanceof Element; parent = parent.getParentNode()) {
            if ("txbxContent".equals(WordMarkPart.wordName(parent))) {
                return true;
            }
        }
        return false;
    }

    private static boolean eligible(Element paragraph) {
        for (Node parent = paragraph.getParentNode(); parent instanceof Element; parent = parent.getParentNode()) {
            switch (WordMarkPart.wordName(parent)) {
                case "body":
                    return true;
                case "tbl":
                case "tr":
                case "tc":
                    break;
                default:
                    return false;
            }
        }
        return false;
    }

    private static int fieldDepthAfter(Element paragraph, NodeList markers, int depth) {
        for (int index = 0; index < markers.getLength(); index++) {
            Element marker = (Element) markers.item(index);
            if (!ownsMarker(paragraph, marker)) {
                continue;
            }
            switch (WordFormattingValues.attribute(marker, "fldCharType")) {
                case "begin":
                    depth++;
                    break;
                case "end":
                    depth = Math.max(0, depth - 1);
                    break;
                default:
                    break;
            }
        }
        return depth;
    }

    private static boolean ownsMarker(Element paragraph, Node marker) {
        for (Node parent = marker.getParentNode(); parent instanceof Element; parent = parent.getParentNode()) {
            if ("p".equals(WordMarkPart.wordName(parent))) {
                return parent == paragraph;
            }
        }
        return false;
    }

    private static void inspect(Element paragraph, int number, WordLiteralReplacement replacement, Report report, boolean apply) {
        WordLiteralText text = new WordLiteralText();
        for (Node child = paragraph.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (RUN.equals(WordMarkPart.wordName(child))) {
                inspectRun(child, number, replacement, report, apply, text);
            } else if (child instanceof Element) {
                text.flush(number, replacement, report, apply);
            }
        }
        text.flush(number, replacement, report, apply);
    }

    private static void inspectRun(Node run, int number, WordLiteralReplacement replacement, Report report, boolean apply, WordLiteralText text) {
        for (Node child = run.getFirstChild(); child != null; child = child.getNextSibling()) {
            String name = WordMarkPart.wordName(child);
            if ("t".equals(name)) {
                text.add((Element) child);
            } else if (child instanceof Element && !"rPr".equals(name)) {
                text.flush(number, replacement, report, apply);
            }
        }
    }

    /** 同一算法生成最多 40 条上下文和全部符合条件的命中数量。@author WangYunL */
    public static final class Report {
        public final String revision;
        public final List<Match> matches = new ArrayList<>(MAX_PREVIEW);
        public int count;

        private Report(String revision) {
            this.revision = revision;
        }

        void match(int paragraph, StringBuilder text, int start, WordLiteralReplacement replacement) {
            if (++count > MAX_MATCHES) {
                throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "匹配超过 2000 处，请使用更精确的查找内容");
            }
            if (matches.size() >= MAX_PREVIEW) {
                return;
            }
            int end = start + replacement.find.length();
            int first = Math.max(0, start - CONTEXT);
            int last = Math.min(text.length(), end + CONTEXT);
            if (first > 0 && Character.isLowSurrogate(text.charAt(first))) {
                first--;
            }
            if (last < text.length() && Character.isLowSurrogate(text.charAt(last))) {
                last++;
            }
            String prefix = (first > 0 ? "…" : "") + text.substring(first, start);
            String suffix = text.substring(end, last) + (last < text.length() ? "…" : "");
            matches.add(new Match(paragraph, prefix, suffix));
        }
    }

    /** 命中上下文可以分别显示查找文字和替换文字。@author WangYunL */
    static final class Match {
        public final int paragraph;
        public final String prefix;
        public final String suffix;

        private Match(int paragraph, String prefix, String suffix) {
            this.paragraph = paragraph;
            this.prefix = prefix;
            this.suffix = suffix;
        }
    }
}
