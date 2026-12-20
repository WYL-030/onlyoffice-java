package com.onlyoffice.conversion;

import org.w3c.dom.Element;
import org.w3c.dom.Node;

import javax.xml.XMLConstants;
import java.util.ArrayList;
import java.util.List;

/** 段内普通文字可跨样式游程匹配，替换文字采用首字符所在的游程。@author WangYunL */
final class WordLiteralText {
    private final StringBuilder text = new StringBuilder();
    private final List<Span> spans = new ArrayList<>();

    void add(Element element) {
        String value = element.getTextContent();
        if (!value.isEmpty()) {
            spans.add(new Span(element, text.length(), text.length() + value.length()));
            text.append(value);
        }
    }

    void flush(int paragraph, WordLiteralReplacement replacement, WordLiteralParagraphs.Report report, boolean apply) {
        List<Integer> matches = new ArrayList<>();
        int length = replacement.find.length();
        for (int start = text.indexOf(replacement.find); start >= 0; start = text.indexOf(replacement.find, start + length)) {
            report.match(paragraph, text, start, replacement);
            if (apply) {
                matches.add(start);
            }
        }
        // 从右到左改写，之前匹配的原始偏移不会随替换文本长度变化。@author WangYunL
        for (int index = matches.size() - 1; index >= 0; index--) {
            int start = matches.get(index);
            replace(start, start + length, replacement.replacement);
        }
        spans.clear();
        text.setLength(0);
    }

    private void replace(int start, int end, String replacement) {
        for (int index = firstAfter(start); index < spans.size(); index++) {
            Span span = spans.get(index);
            if (span.start >= end) {
                break;
            }
            String value = span.element.getTextContent();
            int from = Math.max(0, start - span.start);
            int to = Math.min(span.end, end) - span.start;
            String inserted = start >= span.start ? replacement : "";
            span.element.setTextContent(value.substring(0, from) + inserted + value.substring(to));
            span.element.setAttributeNS(XMLConstants.XML_NS_URI, "xml:space", "preserve");
        }
    }

    private int firstAfter(int position) {
        int low = 0;
        int high = spans.size();
        while (low < high) {
            int middle = (low + high) >>> 1;
            if (spans.get(middle).end <= position) {
                low = middle + 1;
            } else {
                high = middle;
            }
        }
        return low;
    }

    /** 保存文本节点在段内连续文字中的原始偏移。@author WangYunL */
    private static final class Span {
        final Element element;
        final int start;
        final int end;

        private Span(Element element, int start, int end) {
            this.element = element;
            this.start = start;
            this.end = end;
        }
    }
}
