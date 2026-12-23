package com.onlyoffice.workbook.inspection;

import org.apache.poi.ss.util.CellAddress;
import org.w3c.dom.Element;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;

import static com.onlyoffice.workbook.xml.WorkbookRuleXml.child;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.children;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.enabled;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.text;

/** 还原现代 Excel 批注的回复层级，比较键不依赖工作簿生成的人物和讨论编号。@author WangYunL */
final class WorkbookThreadedComments {
    private static final String PERSON_ID = "personId";
    private static final String UNKNOWN = "未署名";
    private static final String MESSAGE = "threadedComment";
    private static final String MENTIONS = "mentions";
    private static final String MENTION = "mention";
    private static final Comparator<Message> TIME_ORDER = Comparator.comparing((Message message) -> message.time)
        .thenComparingInt(message -> message.order);
    private final Map<String, String> people;
    private final Map<String, Message> indexed = new LinkedHashMap<>();
    private final List<Message> messages = new ArrayList<>();
    private final Map<String, CellAddress> legacyAnchors = new LinkedHashMap<>();

    WorkbookThreadedComments(Map<String, String> people) {
        this.people = people;
    }

    static String key(String value) {
        return value.trim().replace("{", "").replace("}", "").toLowerCase(Locale.ROOT);
    }

    void read(Element root) {
        for (Element element : children(root, MESSAGE)) {
            Message message = new Message(element, author(element.getAttribute(PERSON_ID)), mentions(element), messages.size());
            if (message.id.isEmpty() || indexed.putIfAbsent(message.id, message) == null) {
                messages.add(message);
            }
        }
    }

    boolean legacyAnchor(String id, CellAddress address) {
        Message target = indexed.get(id);
        if (target == null || indexed.containsKey(target.parent)) {
            return false;
        }
        legacyAnchors.putIfAbsent(id, address);
        return true;
    }

    void emit(WorkbookCellComments output) {
        Map<String, List<Message>> replies = new LinkedHashMap<>();
        List<Message> roots = new ArrayList<>();
        for (Message message : messages) {
            if (!indexed.containsKey(message.parent)) {
                roots.add(message);
            } else {
                replies.computeIfAbsent(message.parent, key -> new ArrayList<>()).add(message);
            }
        }
        roots.sort(TIME_ORDER);
        replies.values().forEach(items -> items.sort(TIME_ORDER));
        Set<Message> visited = new LinkedHashSet<>();
        roots.forEach(message -> thread(output, message, replies, visited));
        // 非法循环引用也只遍历一次，保留仍能定位到单元格的讨论。@author WangYunL
        messages.forEach(message -> thread(output, message, replies, visited));
    }

    private void thread(WorkbookCellComments output, Message root, Map<String, List<Message>> replies, Set<Message> visited) {
        if (visited.contains(root)) {
            return;
        }
        CellAddress address = legacyAnchors.getOrDefault(root.id, root.address);
        if (address == null) {
            return;
        }
        StringJoiner visible = new StringJoiner("\n");
        visible.add("讨论批注 · " + (root.resolved ? "已解决" : "未解决"));
        List<String> signature = new ArrayList<>();
        signature.add(Boolean.toString(root.resolved));
        Deque<Position> pending = new ArrayDeque<>();
        pending.push(new Position(root, 0, 0));
        int number = 0;
        Instant latest = null;
        while (!pending.isEmpty()) {
            Position next = pending.pop();
            if (visited.add(next.message)) {
                int current = number++;
                latest = latestOf(latest, next.message.time);
                describe(visible, signature, next, current);
                List<Message> related = replies.get(next.message.id);
                if (related != null) {
                    for (int i = related.size() - 1; i >= 0; i--) {
                        pending.push(new Position(related.get(i), next.depth + 1, current));
                    }
                }
            }
        }
        WorkbookCellComments.Activity activity = new WorkbookCellComments.Activity(root.author,
            latest == null ? "" : latest.toString(), number - 1);
        output.discussion(address, signature, visible.toString(), root.resolved, activity);
    }

    /** 使用时间对应的同一时刻比较，缺失时区和不合法的时间值保留为空。@author WangYunL */
    private static Instant latestOf(Instant latest, String saved) {
        if (saved.isEmpty()) {
            return latest;
        }
        try {
            Instant candidate = OffsetDateTime.parse(saved).toInstant();
            return latest == null || candidate.isAfter(latest) ? candidate : latest;
        } catch (DateTimeParseException invalid) {
            return latest;
        }
    }

    private static void describe(StringJoiner visible, List<String> signature, Position position, int number) {
        Message message = position.message;
        signature.add(Integer.toString(position.depth));
        signature.add(message.author);
        signature.add(message.body);
        signature.add(Integer.toString(message.mentions.size()));
        signature.addAll(message.mentions);
        String parent = position.parent == 0 ? "" : "（回应第 " + position.parent + " 条回复）";
        visible.add((number == 0 ? "发起人" : "回复 " + number) + " · " + message.author + parent);
        visible.add(message.body);
        if (!message.mentions.isEmpty()) {
            visible.add("提及 · " + String.join("、", message.mentions));
        }
    }

    private List<String> mentions(Element message) {
        List<String> names = new ArrayList<>();
        for (Element mention : children(child(message, MENTIONS), MENTION)) {
            String person = mention.getAttribute("mentionpersonId");
            if (person.isEmpty()) {
                person = mention.getAttribute("mentionPersonId");
            }
            names.add(author(person));
        }
        return names;
    }

    private String author(String person) {
        return people.getOrDefault(key(person), UNKNOWN);
    }

    /** 消息编号只用于组装树，显示和比较使用已经解析的作者及文字。@author WangYunL */
    private static final class Message {
        final String id;
        final String parent;
        final CellAddress address;
        final String time;
        final int order;
        final String author;
        final String body;
        final boolean resolved;
        final List<String> mentions;

        Message(Element element, String author, List<String> mentions, int order) {
            id = key(element.getAttribute("id"));
            parent = key(element.getAttribute("parentId"));
            address = WorkbookCellComments.address(element.getAttribute("ref"));
            time = element.getAttribute("dT");
            this.order = order;
            this.author = author;
            body = WorkbookCellComments.normalize(text(child(element, "text")));
            resolved = enabled(element, "done");
            this.mentions = mentions;
        }
    }

    /** 显式遍历回复树以保留回复层级。@author WangYunL */
    private static final class Position {
        final Message message;
        final int depth;
        final int parent;

        Position(Message message, int depth, int parent) {
            this.message = message;
            this.depth = depth;
            this.parent = parent;
        }
    }
}
