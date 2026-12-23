package com.onlyoffice.document.template;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.xml.XMLConstants;

/** 段落内找到跨运行的占位符，替换值沿用占位符起始字符的样式。@author WangYunL */
final class WordMergeText {
    private static final int MAX_DEPTH = 96;
    private static final String PARAGRAPH = "p";
    private static final String TEXT = "t";
    private static final Pattern FIELD = Pattern.compile("\\{\\{([^{}\\p{Cntrl}]{1,64})}}");
    private static final Pattern BREAK = Pattern.compile("[\\r\\n\\t]");

    private WordMergeText() {
    }

    static int inspect(Document document, Set<String> fields) {
        int[] occurrences = {0};
        scan(document, band -> {
            Matcher matcher = FIELD.matcher(band.text);
            while (matcher.find()) {
                String name = matcher.group(1).trim();
                if (!name.isEmpty()) {
                    fields.add(name);
                    occurrences[0]++;
                }
            }
        });
        return occurrences[0];
    }

    static void fill(Document document, Map<String, String> values) {
        scan(document, band -> band.replace(values));
    }

    private static void scan(Document document, Consumer<Band> visit) {
        NodeList paragraphs = document.getElementsByTagNameNS("*", PARAGRAPH);
        for (int index = 0; index < paragraphs.getLength(); index++) {
            Node paragraph = paragraphs.item(index);
            if (word(paragraph) && !removedAncestor(paragraph)) {
                Band band = new Band();
                scanChildren(paragraph, band, visit, 0);
                flush(band, visit);
            }
        }
    }

    private static void scanChildren(Node parent, Band band, Consumer<Band> visit, int depth) {
        if (depth > MAX_DEPTH) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Word 模板的正文嵌套过深");
        }
        for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (!word(node) || !(node instanceof Element)) {
                continue;
            }
            String name = node.getLocalName();
            if (TEXT.equals(name)) {
                band.add((Element) node);
            } else if (inline(name)) {
                scanChildren(node, band, visit, depth + 1);
            } else if (container(name)) {
                flush(band, visit);
                scanChildren(node, band, visit, depth + 1);
                flush(band, visit);
            } else if (!ignorable(name)) {
                flush(band, visit);
            }
        }
    }

    private static boolean inline(String name) {
        return "r".equals(name) || "ins".equals(name) || "moveTo".equals(name);
    }

    private static boolean container(String name) {
        return "hyperlink".equals(name) || "sdt".equals(name) || "sdtContent".equals(name) || "smartTag".equals(name);
    }

    private static boolean ignorable(String name) {
        return "rPr".equals(name) || "pPr".equals(name) || name.startsWith("bookmark") || name.startsWith("proofErr");
    }

    private static boolean word(Node node) {
        String namespace = node.getNamespaceURI();
        return namespace != null && namespace.contains("/wordprocessingml/");
    }

    private static boolean removedAncestor(Node node) {
        for (Node parent = node.getParentNode(); parent != null; parent = parent.getParentNode()) {
            String name = parent.getLocalName();
            boolean removed = "del".equals(name) || "moveFrom".equals(name);
            if (word(parent) && removed) {
                return true;
            }
        }
        return false;
    }

    private static void flush(Band band, Consumer<Band> visit) {
        if (band.text.length() > 0) {
            visit.accept(band);
            band.nodes.clear();
            band.text.setLength(0);
        }
    }

    /** 可一起替换的连续文本及其原始位置，不跨段落、换行或字段代码。@author WangYunL */
    private static final class Band {
        final StringBuilder text = new StringBuilder();
        final List<Span> nodes = new ArrayList<>();

        void add(Element node) {
            String value = node.getTextContent();
            if (!value.isEmpty()) {
                nodes.add(new Span(node, text.length(), value.length()));
                text.append(value);
            }
        }

        void replace(Map<String, String> values) {
            List<Patch> patches = new ArrayList<>();
            Matcher matcher = FIELD.matcher(text);
            while (matcher.find()) {
                String replacement = values.get(matcher.group(1).trim());
                if (replacement != null) {
                    patches.add(new Patch(matcher.start(), matcher.end(), replacement));
                }
            }
            // 从右到左改写，前一个占位符的原始偏移保持有效。@author WangYunL
            for (int index = patches.size() - 1; index >= 0; index--) {
                apply(patches.get(index));
            }
            for (Span span : nodes) {
                if (span.changed) {
                    preserveBreaks(span.element);
                }
            }
        }

        private void apply(Patch patch) {
            for (int index = firstAfter(patch.start); index < nodes.size(); index++) {
                Span span = nodes.get(index);
                if (span.start >= patch.end) {
                    break;
                }
                String value = span.element.getTextContent();
                int from = Math.max(0, patch.start - span.start);
                int to = Math.min(span.end, patch.end) - span.start;
                String inserted = patch.start >= span.start ? patch.value : "";
                span.element.setTextContent(value.substring(0, from) + inserted + value.substring(to));
                span.changed = true;
            }
        }

        private int firstAfter(int position) {
            int first = 0;
            int last = nodes.size();
            while (first < last) {
                int middle = (first + last) >>> 1;
                if (nodes.get(middle).end <= position) {
                    first = middle + 1;
                } else {
                    last = middle;
                }
            }
            return first;
        }
    }

    private static void preserveBreaks(Element element) {
        element.setAttributeNS(XMLConstants.XML_NS_URI, "xml:space", "preserve");
        String value = element.getTextContent().replace("\r\n", "\n").replace('\r', '\n');
        Matcher marker = BREAK.matcher(value);
        if (!marker.find()) {
            return;
        }
        Node parent = element.getParentNode();
        Node reference = element.getNextSibling();
        Document document = element.getOwnerDocument();
        element.setTextContent(value.substring(0, marker.start()));
        do {
            String label = "\t".equals(marker.group()) ? "tab" : "br";
            parent.insertBefore(wordElement(element, document, label), reference);
            int start = marker.end();
            boolean next = marker.find();
            Element text = wordElement(element, document, TEXT);
            text.setAttributeNS(XMLConstants.XML_NS_URI, "xml:space", "preserve");
            text.setTextContent(value.substring(start, next ? marker.start() : value.length()));
            parent.insertBefore(text, reference);
            if (!next) {
                break;
            }
        } while (true);
    }

    private static Element wordElement(Element source, Document document, String localName) {
        String prefix = source.getPrefix();
        return document.createElementNS(source.getNamespaceURI(), prefix == null ? localName : prefix + ":" + localName);
    }

    /** 一个文本节点在替换前的字符范围。@author WangYunL */
    private static final class Span {
        final Element element;
        final int start;
        final int end;
        boolean changed;

        Span(Element element, int start, int length) {
            this.element = element;
            this.start = start;
            this.end = start + length;
        }
    }

    /** 一处匹配及对应的纯文本值。@author WangYunL */
    private static final class Patch {
        final int start;
        final int end;
        final String value;

        Patch(int start, int end, String value) {
            this.start = start;
            this.end = end;
            this.value = value;
        }
    }
}
