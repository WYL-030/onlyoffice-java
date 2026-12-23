package com.onlyoffice.document.search;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

/** 读取 Word 正文和 PowerPoint 可见幻灯片中的实际段落。@author WangYunL */
final class OfficeSearchText {
    private static final String PRESENTATION = "ppt/presentation.xml";
    private static final String PARAGRAPH = "p";
    private static final String TEXT = "t";
    private static final String TAB = "tab";
    private static final String LINE_BREAK = "br";

    private OfficeSearchText() {
    }

    static void word(SearchOfficePackage office, SearchableDocumentText text) throws IOException, XMLStreamException {
        office.required("word/document.xml", reader -> paragraphs(reader, text, true, 0));
    }

    static void slides(SearchOfficePackage office, SearchableDocumentText text) throws IOException, XMLStreamException {
        Map<String, String> links = office.relationships(PRESENTATION);
        List<String> order = office.required(PRESENTATION, reader -> {
            List<String> slides = new ArrayList<>();
            while (reader.hasNext()) {
                if (reader.next() == XMLStreamReader.START_ELEMENT && "sldId".equals(reader.getLocalName())) {
                    slides.add(links.get(SearchOfficePackage.relationshipId(reader)));
                }
            }
            return slides;
        });
        for (int index = 0; index < order.size() && !text.partial; index++) {
            String part = order.get(index);
            if (part == null || !part.startsWith("ppt/slides/")) {
                continue;
            }
            int position = index + 1;
            office.required(part, reader -> {
                reader.nextTag();
                String show = SearchOfficePackage.value(reader, "show");
                return "0".equals(show) || "false".equals(show) ? 0 : paragraphs(reader, text, false, position);
            });
        }
    }

    private static int paragraphs(XMLStreamReader reader, SearchableDocumentText text, boolean word, int slide)
        throws XMLStreamException {
        Deque<StringBuilder> paragraphs = new ArrayDeque<>();
        int revision = 0;
        int count = 0;
        while (reader.hasNext() && !text.partial) {
            int event = reader.next();
            if (revision > 0) {
                if (event == XMLStreamReader.START_ELEMENT) {
                    revision++;
                } else if (event == XMLStreamReader.END_ELEMENT) {
                    revision--;
                }
                continue;
            }
            if (!paragraphElement(reader, event, word)) {
                continue;
            }
            String name = reader.getLocalName();
            if (event == XMLStreamReader.START_ELEMENT) {
                boolean removed = "del".equals(name) || "moveFrom".equals(name);
                if (word && removed) {
                    revision = 1;
                } else {
                    append(reader, paragraphs, name);
                }
            } else if (PARAGRAPH.equals(name) && !paragraphs.isEmpty()) {
                String location = word ? "正文第 " + (++count) + " 段" : "第 " + slide + " 张幻灯片";
                text.add(paragraphs.pop().toString(), location, 0);
            }
        }
        return count;
    }

    private static boolean paragraphElement(XMLStreamReader reader, int event, boolean word) {
        if (event != XMLStreamReader.START_ELEMENT && event != XMLStreamReader.END_ELEMENT) {
            return false;
        }
        String namespace = reader.getNamespaceURI();
        return namespace != null && namespace.contains(word ? "/wordprocessingml/" : "/drawingml/");
    }

    private static void append(XMLStreamReader reader, Deque<StringBuilder> paragraphs, String name) throws XMLStreamException {
        if (PARAGRAPH.equals(name)) {
            paragraphs.push(new StringBuilder());
        } else if (!paragraphs.isEmpty()) {
            if (TEXT.equals(name)) {
                paragraphs.peek().append(reader.getElementText());
            } else if (TAB.equals(name) || LINE_BREAK.equals(name)) {
                paragraphs.peek().append(' ');
            }
        }
    }
}
