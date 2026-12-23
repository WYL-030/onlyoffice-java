package com.onlyoffice.word.inspection;

import com.onlyoffice.word.xml.WordCommentAnchors;
import com.onlyoffice.word.xml.WordCommentDefinitions;
import com.onlyoffice.word.xml.WordMarkPart;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** 列出原正文中的批注、回复及解决状态，保留无原文锚点的批注。@author WangYunL */
final class WordCommentInventory {
    private static final int MAX_MESSAGE = 800;
    private static final int MAX_AUTHOR = 120;
    private static final int MAX_REPLIES = 40;

    private WordCommentInventory() {
    }

    static List<ThreadEntry> read(WordMarkPart body, WordCommentDefinitions comments) {
        return read(body, comments, false);
    }

    /** 汇总导出使用同一顺序和锚点，文本与回复留给导出端按容量核验。@author WangYunL */
    static List<ThreadEntry> read(WordMarkPart body, WordCommentDefinitions comments, boolean full) {
        Map<String, WordCommentAnchors.Range> ranges = body.commentAnchors().entries();
        List<ThreadEntry> result = new ArrayList<>();
        comments.discussions().forEach((id, discussion) -> {
            WordCommentAnchors.Range range = ranges.get(id);
            result.add(new ThreadEntry(id, discussion, range == null ? null : range.start(), full));
        });
        result.sort(Comparator.comparingInt((ThreadEntry item) -> item.paragraph == 0 ? Integer.MAX_VALUE : item.paragraph)
            .thenComparingInt(item -> item.offset).thenComparing(item -> item.id));
        return result;
    }

    private static String clip(String text, int limit) {
        return text.codePointCount(0, text.length()) > limit ? text.substring(0, text.offsetByCodePoints(0, limit)) + "…" : text;
    }

    /** 根批注和有限的预览回复。无锚点时 paragraph 为 0。@author WangYunL */
    static final class ThreadEntry {
        public final String id;
        public final int paragraph;
        public final String author;
        public final String text;
        public final boolean resolved;
        public final int replyCount;
        public final List<Message> replies = new ArrayList<>();
        private final int offset;

        ThreadEntry(String id, WordCommentDefinitions.Discussion discussion, WordCommentAnchors.Point start, boolean full) {
            this.id = id;
            paragraph = start == null ? 0 : start.paragraph + 1;
            offset = start == null ? 0 : start.offset;
            author = full ? discussion.root.author : clip(discussion.root.author, MAX_AUTHOR);
            text = full ? discussion.root.text : clip(discussion.root.text, MAX_MESSAGE);
            resolved = discussion.root.resolved;
            List<WordCommentDefinitions.Entry> source = discussion.replies();
            replyCount = source.size();
            int limit = full ? replyCount : Math.min(MAX_REPLIES, replyCount);
            for (int index = 0; index < limit; index++) {
                replies.add(new Message(source.get(index), full));
            }
        }
    }

    /** 回复文本只作为只读摘要返回。@author WangYunL */
    static final class Message {
        public final String author;
        public final String text;

        Message(WordCommentDefinitions.Entry source, boolean full) {
            author = full ? source.author : clip(source.author, MAX_AUTHOR);
            text = full ? source.text : clip(source.text, MAX_MESSAGE);
        }
    }
}
