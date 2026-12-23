package com.onlyoffice.word.inspection;

import com.onlyoffice.word.xml.WordOutlineHeadings;

import java.text.Normalizer;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** 使用完整标题和值所属的父章节识别同级重名。@author WangYunL */
final class WordOutlineDuplicateTitles {
    private static final Pattern SPACES = Pattern.compile("\\s+", Pattern.UNICODE_CHARACTER_CLASS);

    private WordOutlineDuplicateTitles() {
    }

    static Group[] find(List<WordOutlineHeadings.Heading> headings) {
        Group[] matches = new Group[headings.size()];
        Deque<Branch> ancestors = new ArrayDeque<>();
        ancestors.push(new Branch(0));
        for (int index = 0; index < headings.size(); index++) {
            WordOutlineHeadings.Heading heading = headings.get(index);
            while (ancestors.peek().level >= heading.level) {
                ancestors.pop();
            }
            Branch parent = ancestors.peek();
            Map<String, Group> peers = parent.children.computeIfAbsent(heading.level, ignored -> new HashMap<>(8));
            String title = SPACES.matcher(Normalizer.normalize(heading.title, Normalizer.Form.NFKC))
                .replaceAll(" ").trim().toLowerCase(Locale.ROOT);
            Group group = peers.get(title);
            if (group == null) {
                group = new Group(index + 1);
                peers.put(title, group);
            }
            group.count++;
            matches[index] = group;
            ancestors.push(new Branch(heading.level));
        }
        return matches;
    }

    /** 只返回组首和数量，避免多个重名条目重复携带同一列表。@author WangYunL */
    static final class Group {
        final int first;
        int count;

        Group(int first) {
            this.first = first;
        }
    }

    /** 只保留当前展开路径上的标题分支与其直属标题索引。@author WangYunL */
    private static final class Branch {
        final int level;
        final Map<Integer, Map<String, Group>> children = new HashMap<>(4);

        Branch(int level) {
            this.level = level;
        }
    }
}
