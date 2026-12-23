package com.onlyoffice.word.comparison;

import com.onlyoffice.word.xml.WordMarkPart;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** 用保持完整文字的正文段落识别相对调序，沿用既有文字对齐作为稳定参照。@author WangYunL */
final class WordParagraphMoves {
    private static final String WORD_2010 = "http://schemas.microsoft.com/office/word/2010/wordml";
    private static final String WORD_2012 = "http://schemas.microsoft.com/office/word/2012/wordml";
    private static final Pattern HEX_ID = Pattern.compile("[0-7][0-9a-fA-F]{7}");
    private static final Pattern GUID = Pattern.compile("\\{[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}\\}");
    private static final String HEX_ZERO = "00000000";
    private static final String GUID_ZERO = "{00000000-0000-0000-0000-000000000000}";
    private static final int ABSENT = -1;

    private WordParagraphMoves() {
    }

    /** Word 文档来源标识一致时，才使用段落标识区分相同的重复内容。@author WangYunL */
    static boolean sharesParagraphIds(Document originalSettings, Document revisedSettings) {
        String originalFamily = documentId(originalSettings, WORD_2012, GUID, GUID_ZERO);
        String revisedFamily = documentId(revisedSettings, WORD_2012, GUID, GUID_ZERO);
        if (!originalFamily.isEmpty() && !revisedFamily.isEmpty()) {
            return originalFamily.equals(revisedFamily);
        }
        String original = documentId(originalSettings, WORD_2010, HEX_ID, HEX_ZERO);
        return !original.isEmpty() && original.equals(documentId(revisedSettings, WORD_2010, HEX_ID, HEX_ZERO));
    }

    private static String documentId(Document settings, String namespace, Pattern format, String zero) {
        if (settings == null) {
            return "";
        }
        for (Node node = settings.getDocumentElement().getFirstChild(); node != null; node = node.getNextSibling()) {
            if (namespace.equals(node.getNamespaceURI()) && "docId".equals(node.getLocalName())) {
                return validId(((Element) node).getAttributeNS(namespace, "val"), format, zero);
            }
        }
        return "";
    }

    private static String validId(String id, Pattern format, String zero) {
        return !zero.equals(id) && format.matcher(id).matches() ? id.toUpperCase(Locale.ROOT) : "";
    }

    static List<Pair> find(Side original, Side revised) {
        List<Pair> pairs = new ArrayList<>();
        int previousRevised = ABSENT;
        boolean reordered = false;
        for (int i = 0; i < original.text.size(); i++) {
            int candidate = original.find(i, revised);
            if (candidate >= 0) {
                boolean trusted = original.retained(i, candidate) && revised.retained(candidate, i);
                pairs.add(new Pair(i, candidate, trusted));
                reordered |= candidate < previousRevised;
                previousRevised = candidate;
            }
        }
        if (!reordered) {
            return Collections.emptyList();
        }
        BitSet stable = stableOrder(pairs, revised.text.size());
        List<Pair> result = new ArrayList<>();
        for (int i = stable.nextClearBit(0); i < pairs.size(); i = stable.nextClearBit(i + 1)) {
            result.add(pairs.get(i));
        }
        return result;
    }

    /** 找到新版段落序号的加权最长递增子序列，前缀最大值用树状数组维护。@author WangYunL */
    private static BitSet stableOrder(List<Pair> pairs, int revisedSize) {
        int[] previous = new int[pairs.size() + 1];
        int[] score = new int[previous.length];
        int[] prefixes = new int[revisedSize + 1];
        int best = 0;
        for (int i = 1; i < previous.length; i++) {
            Pair pair = pairs.get(i - 1);
            for (int at = pair.revised; at > 0; at -= at & -at) {
                if (score[prefixes[at]] > score[previous[i]]) {
                    previous[i] = prefixes[at];
                }
            }
            // 已有完整文字对齐优先，只有参考数量相同时才比较整个保留顺序的长度。@author WangYunL
            score[i] = score[previous[i]] + (pair.trusted ? previous.length : 1);
            for (int at = pair.revised + 1; at < prefixes.length; at += at & -at) {
                if (score[i] > score[prefixes[at]]) {
                    prefixes[at] = i;
                }
            }
            if (score[i] > score[best]) {
                best = i;
            }
        }
        BitSet stable = new BitSet(pairs.size());
        while (best > 0) {
            stable.set(best - 1);
            best = previous[best];
        }
        return stable;
    }

    /** 使用源坐标建索引，重复键失去唯一性后保持不可配对。@author WangYunL */
    static final class Side {
        private final List<String> text;
        private final List<BitSet> marks;
        private final int[] correspondence;
        private final String[] identifiers;
        private final Map<String, Integer> byText = new HashMap<>(16);
        private final Map<String, Integer> byId = new HashMap<>(16);

        Side(WordMarkPart part, List<String> text, List<BitSet> marks, int[] correspondence, boolean useId) {
            this.text = text;
            this.marks = marks;
            this.correspondence = correspondence;
            identifiers = useId ? new String[text.size()] : null;
            for (int i = 0; i < text.size(); i++) {
                Element paragraph = part.paragraphElement(i);
                if (!part.ordinaryBodyParagraph(i) || blank(text.get(i))) {
                    continue;
                }
                byText.merge(text.get(i), i, (previous, duplicate) -> ABSENT);
                if (identifiers != null) {
                    String id = validId(paragraph.getAttributeNS(WORD_2010, "paraId"), HEX_ID, HEX_ZERO);
                    if (!id.isEmpty()) {
                        identifiers[i] = id;
                        byId.merge(id, i, (previous, duplicate) -> ABSENT);
                    }
                }
            }
        }

        private static boolean blank(String text) {
            return text.codePoints().allMatch(value -> Character.isWhitespace(value) || Character.isSpaceChar(value));
        }

        private int find(int index, Side other) {
            if (identifiers != null && identifiers[index] != null) {
                String id = identifiers[index];
                int paired = other.byId.getOrDefault(id, ABSENT);
                boolean unique = byId.getOrDefault(id, ABSENT) == index && paired >= 0;
                if (unique && text.get(index).equals(other.text.get(paired))) {
                    return paired;
                }
            }
            String paragraph = text.get(index);
            return byText.getOrDefault(paragraph, ABSENT) == index ? other.byText.getOrDefault(paragraph, ABSENT) : ABSENT;
        }

        private boolean retained(int from, int to) {
            return correspondence[from] == to && marks.get(from).isEmpty();
        }
    }

    /** 每个原稿段落最多对应一个新版正文段落。@author WangYunL */
    static final class Pair {
        final int original;
        final int revised;
        private final boolean trusted;

        private Pair(int original, int revised, boolean trusted) {
            this.original = original;
            this.revised = revised;
            this.trusted = trusted;
        }
    }
}
