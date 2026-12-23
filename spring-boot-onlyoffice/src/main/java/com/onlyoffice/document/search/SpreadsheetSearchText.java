package com.onlyoffice.document.search;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

/** 按工作簿中的可见工作表定位已保存的单元格，保留实际表名及坐标。@author WangYunL */
final class SpreadsheetSearchText {
    private static final String WORKBOOK = "xl/workbook.xml";
    private static final String SHARED_STRINGS = "xl/sharedStrings.xml";

    private SpreadsheetSearchText() {
    }

    static void read(SearchOfficePackage office, SearchableDocumentText text) throws IOException, XMLStreamException {
        Map<String, String> links = office.relationships(WORKBOOK);
        Map<String, String> sheets = office.required(WORKBOOK, reader -> readSheets(reader, links));
        List<String> strings = office.contains(SHARED_STRINGS)
            ? office.required(SHARED_STRINGS, SpreadsheetSearchText::sharedStrings) : Collections.emptyList();
        for (Map.Entry<String, String> sheet : sheets.entrySet()) {
            office.required(sheet.getValue(), reader -> readCells(reader, strings, text, sheet.getKey()));
            if (text.partial) {
                break;
            }
        }
    }

    private static Map<String, String> readSheets(XMLStreamReader reader, Map<String, String> links) throws XMLStreamException {
        Map<String, String> sheets = new LinkedHashMap<>();
        while (reader.hasNext()) {
            if (reader.next() != XMLStreamReader.START_ELEMENT || !"sheet".equals(reader.getLocalName())) {
                continue;
            }
            String state = SearchOfficePackage.value(reader, "state");
            String target = links.get(SearchOfficePackage.relationshipId(reader));
            boolean visible = state.isEmpty() || "visible".equals(state);
            if (visible && target != null && target.startsWith("xl/worksheets/")) {
                sheets.put(SearchOfficePackage.value(reader, "name"), target);
            }
        }
        return sheets;
    }

    private static List<String> sharedStrings(XMLStreamReader reader) throws XMLStreamException {
        List<String> strings = new ArrayList<>();
        while (reader.hasNext()) {
            if (reader.next() == XMLStreamReader.START_ELEMENT && "si".equals(reader.getLocalName())) {
                strings.add(readValue(reader, false));
            }
        }
        return strings;
    }

    private static Void readCells(XMLStreamReader reader, List<String> strings, SearchableDocumentText text, String sheet)
        throws XMLStreamException {
        while (reader.hasNext() && !text.partial) {
            if (reader.next() != XMLStreamReader.START_ELEMENT || !"c".equals(reader.getLocalName())) {
                continue;
            }
            String location = sheet + " · " + SearchOfficePackage.value(reader, "r");
            String type = SearchOfficePackage.value(reader, "t");
            String value = readValue(reader, true);
            if ("s".equals(type)) {
                value = sharedString(strings, value);
            }
            text.add(value, location, 0);
        }
        return null;
    }

    private static String sharedString(List<String> strings, String value) {
        try {
            int index = Integer.parseInt(value.trim());
            return index < 0 || index >= strings.size() ? "" : strings.get(index);
        } catch (NumberFormatException ignored) {
            return "";
        }
    }

    /** 拼接可见的富文本运行，公式只索引已保存的单元格值。@author WangYunL */
    private static String readValue(XMLStreamReader reader, boolean cell) throws XMLStreamException {
        StringBuilder value = new StringBuilder();
        boolean phonetic = false;
        while (reader.hasNext()) {
            int event = reader.next();
            if (event == XMLStreamReader.START_ELEMENT) {
                String tag = reader.getLocalName();
                boolean text = "t".equals(tag) || (cell && "v".equals(tag));
                if ("rPh".equals(tag)) {
                    phonetic = true;
                } else if (!phonetic && text) {
                    value.append(reader.getElementText());
                }
            } else if (event == XMLStreamReader.END_ELEMENT) {
                String tag = reader.getLocalName();
                if ((cell ? "c" : "si").equals(tag)) {
                    break;
                }
                if ("rPh".equals(tag)) {
                    phonetic = false;
                }
            }
        }
        return value.toString();
    }
}
