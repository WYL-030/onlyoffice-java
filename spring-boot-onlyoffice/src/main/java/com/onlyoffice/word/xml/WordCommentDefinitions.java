package com.onlyoffice.word.xml;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.onlyoffice.word.comparison.MarkedDocxPair;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 提取 Word 批注讨论串和扩展回复关系，沿用现有可见文字投影。@author WangYunL */
public final class WordCommentDefinitions {
    private static final String COMMENT = "comment";
    private static final String PARA_ID = "paraId";
    private static final String WORD_2010 = "http://schemas.microsoft.com/office/word/2010/wordml";
    private static final String WORD_2012 = "http://schemas.microsoft.com/office/word/2012/wordml";
    private static final String WORD_COMMENT_IDS = "http://schemas.microsoft.com/office/word/2016/wordml/cid";
    private static final int MAX_COMMENTS = 10000;
    private static final int TEXT_PREVIEW = 240;
    private static final int AUTHOR_PREVIEW = 40;
    private static final int REPLY_PREVIEW = 5;
    private final Map<String, Discussion> discussions = new HashMap<>(16);

    public WordCommentDefinitions(Document document, Document extensions, Document identifiers) {
        if (document == null) {
            return;
        }
        Map<String, Element> byParagraph = metadata(extensions, WORD_2012, "commentEx");
        Map<String, Element> ids = metadata(identifiers, WORD_COMMENT_IDS, "commentId");
        Map<String, Entry> entries = readEntries(document, byParagraph, ids);
        Map<String, Entry> byId = new HashMap<>(16);
        for (Entry comment : entries.values()) {
            if (!comment.paragraph.isEmpty()) {
                byId.putIfAbsent(comment.paragraph, comment);
            }
        }
        Map<Entry, List<Entry>> replies = new IdentityHashMap<>();
        for (Entry comment : entries.values()) {
            Entry parent = byId.get(comment.parent);
            if (parent != null && parent != comment) {
                replies.computeIfAbsent(parent, key -> new ArrayList<>()).add(comment);
            }
        }
        for (Map.Entry<String, Entry> comment : entries.entrySet()) {
            Entry root = comment.getValue();
            Entry parent = byId.get(root.parent);
            if (parent == null || parent == root) {
                discussions.put(comment.getKey(), new Discussion(root, replies));
            }
        }
    }

    public Discussion discussion(String id) {
        return discussions.get(id);
    }

    public Map<String, Discussion> discussions() {
        return Collections.unmodifiableMap(discussions);
    }

    /**
     * 判断文档是否缺少批注讨论，保持该内部判断不参与 JSON 映射。
     *
     * @return 没有批注讨论时返回 true
     * @author WangYunL
     * @since 2026-12-23
     */
    @JsonIgnore
    public boolean isEmpty() {
        return discussions.isEmpty();
    }

    private static Map<String, Element> metadata(Document file, String namespace, String tag) {
        Map<String, Element> results = new HashMap<>(16);
        if (file == null) {
            return results;
        }
        for (Node n = file.getDocumentElement().getFirstChild(); n != null; n = n.getNextSibling()) {
            if (namespace.equals(n.getNamespaceURI()) && tag.equals(n.getLocalName())) {
                Element e = (Element) n;
                String id = hex(e, namespace, PARA_ID);
                if (!id.isEmpty()) {
                    results.putIfAbsent(id, e);
                }
                if (results.size() > MAX_COMMENTS) {
                    throw MarkedDocxPair.tooLarge();
                }
            }
        }
        return results;
    }

    private static Map<String, Entry> readEntries(Document document, Map<String, Element> extensions, Map<String, Element> ids) {
        WordMarkPart view = new WordMarkPart(document);
        List<String> text = view.texts();
        Map<Element, List<String>> lines = new IdentityHashMap<>();
        Map<Element, String> last = new IdentityHashMap<>();
        for (int i = 0; i < view.paragraphCount(); i++) {
            Element paragraph = view.paragraphElement(i);
            for (Node node = paragraph.getParentNode(); node instanceof Element; node = node.getParentNode()) {
                if (COMMENT.equals(WordMarkPart.wordName(node))) {
                    Element owner = (Element) node;
                    lines.computeIfAbsent(owner, key -> new ArrayList<>()).add(text.get(i));
                    last.put(owner, hex(paragraph, WORD_2010, PARA_ID));
                    break;
                }
            }
        }
        Map<String, Entry> comments = new LinkedHashMap<>();
        for (Node node = document.getDocumentElement().getFirstChild(); node != null; node = node.getNextSibling()) {
            if (!COMMENT.equals(WordMarkPart.wordName(node))) {
                continue;
            }
            Element comment = (Element) node;
            String id = WordFormattingValues.attribute(comment, "id");
            if (!id.isEmpty()) {
                String para = last.getOrDefault(comment, "");
                String body = String.join("\n", lines.getOrDefault(comment, Collections.emptyList()));
                comments.putIfAbsent(id, new Entry(comment, body, para, extensions.get(para), ids.get(para)));
            }
            if (comments.size() > MAX_COMMENTS) {
                throw MarkedDocxPair.tooLarge();
            }
        }
        return comments;
    }

    private static String hex(Element element, String namespace, String key) {
        return element == null ? "" : element.getAttributeNS(namespace, key).toUpperCase(Locale.ROOT);
    }

    private static String preview(String value, int max) {
        String text = value.replace('\r', ' ').replace('\n', ' ').trim();
        if (text.length() <= max) {
            return text;
        }
        int end = Character.isHighSurrogate(text.charAt(max - 1)) ? max - 1 : max;
        return text.substring(0, end) + "…";
    }

    /** 按源文件中的顺序保留回复，子回复属于自己的父级。@author WangYunL */
    public static final class Discussion {
        @JsonIgnore
        public final Entry root;
        private final List<Entry> replies = new ArrayList<>();
        private final List<Integer> replyParents = new ArrayList<>();

        private Discussion(Entry root, Map<Entry, List<Entry>> children) {
            this.root = root;
            Deque<Entry> pending = new ArrayDeque<>();
            Map<Entry, Integer> parentIndex = new IdentityHashMap<>();
            addChildren(root, 0, children, pending, parentIndex);
            while (!pending.isEmpty()) {
                Entry reply = pending.removeFirst();
                replies.add(reply);
                replyParents.add(parentIndex.get(reply));
                addChildren(reply, replies.size(), children, pending, parentIndex);
            }
        }

        public List<Entry> replies() {
            return Collections.unmodifiableList(replies);
        }

        private static void addChildren(Entry parent, int index, Map<Entry, List<Entry>> children,
                                        Deque<Entry> pending, Map<Entry, Integer> parentIndex) {
            for (Entry child : children.getOrDefault(parent, Collections.emptyList())) {
                if (parentIndex.putIfAbsent(child, index) == null) {
                    pending.addLast(child);
                }
            }
        }

        public boolean same(Discussion other) {
            if (!root.same(other.root) || !replyParents.equals(other.replyParents)) {
                return false;
            }
            for (int i = 0; i < replies.size(); i++) {
                if (!replies.get(i).same(other.replies.get(i))) {
                    return false;
                }
            }
            return true;
        }

        public String describe(Discussion other) {
            StringBuilder result = new StringBuilder(root.resolved ? "已解决" : "未解决")
                .append(" · ").append(root.describe()).append("；回复 ").append(replies.size()).append(" 条");
            int start = firstChangedReply(other);
            int end = Math.min(replies.size(), start + REPLY_PREVIEW);
            for (int i = start; i < end; i++) {
                result.append("；回复 ").append(i + 1).append(" ").append(replies.get(i).describe());
            }
            if (end < replies.size()) {
                result.append("；…");
            }
            return result.toString();
        }

        private int firstChangedReply(Discussion other) {
            if (other == null) {
                return 0;
            }
            int i = 0;
            while (i < replies.size() && i < other.replies.size()) {
                if (!replies.get(i).same(other.replies.get(i)) || !replyParents.get(i).equals(other.replyParents.get(i))) {
                    break;
                }
                i++;
            }
            return i;
        }
    }

    /** 保留比较所需的完整正文；界面摘要按 Unicode 字符边界裁剪。@author WangYunL */
    public static final class Entry {
        @JsonIgnore
        public final String author;
        @JsonIgnore
        public final String text;
        @JsonIgnore
        public final String identifier;
        private final String paragraph;
        private final String parent;
        @JsonIgnore
        public final boolean resolved;

        private Entry(Element comment, String text, String paragraph, Element extended, Element durable) {
            this.text = text;
            this.paragraph = paragraph;
            author = WordFormattingValues.attribute(comment, "author");
            parent = hex(extended, WORD_2012, "paraIdParent");
            identifier = hex(durable, WORD_COMMENT_IDS, "durableId");
            String done = hex(extended, WORD_2012, "done");
            resolved = !done.isEmpty() && WordFormattingValues.enabled(done);
        }

        private boolean same(Entry other) {
            return resolved == other.resolved && author.equals(other.author) && text.equals(other.text);
        }

        private String describe() {
            return (author.isEmpty() ? "未署名" : preview(author, AUTHOR_PREVIEW)) + "：" + preview(text, TEXT_PREVIEW);
        }
    }
}
