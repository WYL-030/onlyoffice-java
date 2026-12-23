package com.onlyoffice.word.comparison;

import com.onlyoffice.word.comparison.WordContentControlPart.Control;
import com.onlyoffice.word.xml.WordCommentDefinitions;
import com.onlyoffice.word.xml.WordComparisonScope;
import com.onlyoffice.word.xml.WordFieldInstruction;
import com.onlyoffice.word.xml.WordFormattingStyles;
import com.onlyoffice.word.xml.WordFormattingValues;
import com.onlyoffice.word.xml.WordMarkPart;
import com.onlyoffice.word.xml.WordNavigationBookmarks;
import com.onlyoffice.word.xml.WordNumberingDefinitions;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.StringJoiner;

/** 从已经用于着色的两个位图恢复成对变化和共同段落，避免再用一套文字比较规则。@author WangYunL */
final class WordNavigationStory {
    private static final int SNIPPET = 80;
    private static final int MAX_ITEMS = 10000;
    private static final int TARGET_ANCHORS = 2500;
    private static final int ABSENT = -1;
    private static final int NEXT_LINE_CHARACTER = 0x85;
    private final Side left;
    private final Side right;
    private final String story;
    private final WordComparisonScope scope;
    private final List<Item> items = new ArrayList<>();
    private final List<WordStructureDiff.Change> tableLayouts = new ArrayList<>();
    private final WordFormatComparison formatting;
    private final WordHyperlinkComparison links;
    private WordComparisonOutline originalOutline;
    private WordComparisonOutline revisedOutline;

    WordNavigationStory(WordComparisonScope scope, WordMarkPart oldPart, WordMarkPart newPart,
                        InPlaceTextDiff.Result marks, String prefix, WordFormattingStyles oldStyles, WordFormattingStyles newStyles,
                        WordHyperlinkComparison links) {
        this.scope = scope;
        story = scope.label;
        left = new Side(oldPart, marks.original, prefix + "O");
        right = new Side(newPart, marks.revised, prefix + "N");
        formatting = new WordFormatComparison(oldPart, oldStyles, left.text.size(), newPart, newStyles, right.text.size());
        this.links = links;
        collectText();
        collectAlignment();
        left.near = nearest(left.match, right.text.size());
        right.near = nearest(right.match, left.text.size());
    }

    List<BitSet> formattingMarks(boolean original) {
        return formatting.marks(original);
    }

    int[] correspondence() {
        return left.match;
    }

    /** 页面分节使用双向都匹配的段落作为配对依据。@author WangYunL */
    int[] revisedCorrespondence() {
        return right.match;
    }

    void collectStructures(List<WordStructureDiff.Change> changes) {
        for (WordStructureDiff.Change change : changes) {
            if (ComparisonNavigation.TABLE_LAYOUT.equals(change.kind)) {
                if (tableLayouts.size() >= MAX_ITEMS) {
                    throw MarkedDocxPair.tooLarge();
                }
                tableLayouts.add(change);
                continue;
            }
            Item item = new Item(change.kind, change.label, change.before, change.after,
                change.originalParagraph, change.revisedParagraph, ABSENT, ABSENT);
            item.images = change.images;
            item.table = change.table;
            item.originalScope = structureScope(left, change.originalParagraph, change.before, change.table);
            item.revisedScope = structureScope(right, change.revisedParagraph, change.after, change.table);
            add(item);
        }
    }

    /** 给表格文字差异附加真实网格；单侧编辑只使用内容对齐确认的段落作为对侧参照。@author WangYunL */
    void collectTableText(WordStructureDiff.Part originalStructure, WordStructureDiff.Part revisedStructure) {
        for (Item item : items) {
            if (item.context == null) {
                continue;
            }
            WordStructureLayout.Cell original = originalStructure.cellAt(left.part, item.original);
            WordStructureLayout.Cell revised = revisedStructure.cellAt(right.part, item.revised);
            if (original == null && revised == null) {
                continue;
            }
            WordStructureLayout.Cell originalReference = item.original < 0
                ? originalStructure.cellAt(left.part, item.context.paragraph(true)) : null;
            WordStructureLayout.Cell revisedReference = item.revised < 0
                ? revisedStructure.cellAt(right.part, item.context.paragraph(false)) : null;
            item.table = ComparisonTableDetail.cellText(original, revised, originalReference, revisedReference, item.context);
        }
    }

    private void collectText() {
        Cursor a = new Cursor(left);
        Cursor b = new Cursor(right);
        while (a.has() || b.has()) {
            List<Piece> old = a.consumeChanges();
            List<Piece> revised = b.consumeChanges();
            for (int i = 0; i < Math.max(old.size(), revised.size()); i++) {
                Piece x = i < old.size() ? old.get(i) : null;
                Piece y = i < revised.size() ? revised.get(i) : null;
                int p = x == null ? ABSENT : x.paragraph;
                int q = y == null ? ABSENT : y.paragraph;
                if (x != null && y != null) {
                    match(p, q, 1);
                    links.replaced(p, x.start, x.end, q, y.start, y.end);
                }
                String label = p >= 0 ? left.label(p, story) : right.label(q, story);
                Item item = new Item("text", label, x == null ? "" : x.summary, y == null ? "" : y.summary,
                    p, q, x == null ? ABSENT : x.start, y == null ? ABSENT : y.start);
                item.originalScope = paragraphScope(left, p);
                item.revisedScope = paragraphScope(right, q);
                item.whitespaceOnly = (x == null || x.whitespaceOnly) && (y == null || y.whitespaceOnly);
                item.context = new ComparisonTextContext(context(x, a, y, b, old.isEmpty()),
                    context(y, b, x, a, revised.isEmpty()));
                add(item);
            }
            if (a.has() && b.has()) {
                int length = Math.min(a.unchangedLength(), b.unchangedLength());
                if (length <= 0 || !a.value().regionMatches(a.offset, b.value(), b.offset, length)) {
                    throw new IllegalStateException("文字比较与定位坐标不一致");
                }
                match(a.paragraph, b.paragraph, length);
                formatting.retained(a.paragraph, a.offset, b.paragraph, b.offset, length);
                links.retained(a.paragraph, a.offset, b.paragraph, b.offset, length);
                a.retain(length);
                b.retain(length);
            } else if (a.has() || b.has()) {
                throw new IllegalStateException("共同文本无法对应");
            }
        }
    }

    /** 单侧小改动用已比对的相邻保留字符找出另一侧句子，整段新增或删除留空。@author WangYunL */
    private ComparisonTextContext.Range context(Piece piece, Cursor cursor, Piece other, Cursor otherCursor, boolean noChanges) {
        if (piece != null) {
            return range(cursor, piece.paragraph, piece.start, piece.end, ComparisonTextContext.Retained.NONE);
        }
        if (!noChanges || other == null) {
            return null;
        }
        boolean sharedFollowing = otherCursor.paragraph == other.paragraph && otherCursor.offset == other.end;
        boolean sharedLeading = otherCursor.lastKeptParagraph == other.paragraph && otherCursor.lastKeptEnd == other.start;
        if (sharedFollowing && cursor.has()) {
            boolean samePosition = cursor.lastKeptParagraph == cursor.paragraph && cursor.lastKeptEnd == cursor.offset;
            ComparisonTextContext.Retained retained = sharedLeading && samePosition ? ComparisonTextContext.Retained.BOTH : ComparisonTextContext.Retained.FOLLOWING;
            return range(cursor, cursor.paragraph, cursor.offset, cursor.offset, retained);
        }
        if (sharedLeading && cursor.lastKeptParagraph >= 0) {
            return range(cursor, cursor.lastKeptParagraph, cursor.lastKeptEnd, cursor.lastKeptEnd, ComparisonTextContext.Retained.LEADING);
        }
        return null;
    }

    private ComparisonTextContext.Range range(Cursor cursor, int paragraph, int start, int end, ComparisonTextContext.Retained retained) {
        Side side = cursor.side;
        return new ComparisonTextContext.Range(side.label(paragraph, story), side.text.get(paragraph), paragraph, start, end, retained);
    }

    private void collectAlignment() {
        for (int i = 0; i < left.text.size(); i++) {
            int other = left.match[i];
            if (other < 0 || right.match[other] != i) {
                continue;
            }
            String line = left.text.get(i);
            if (!line.isEmpty() && line.equals(right.text.get(other))) {
                formatting.alignment(i, other, line.length());
            }
        }
    }

    private void add(Item item) {
        if (items.size() >= MAX_ITEMS) {
            throw MarkedDocxPair.tooLarge();
        }
        items.add(item);
    }

    /** 在回退段落分配之前确认真实的差异位置。@author WangYunL */
    private WordComparisonScope paragraphScope(Side side, int paragraph) {
        return paragraph < 0 ? null : scope.at(side.part, paragraph);
    }

    private WordComparisonScope structureScope(Side side, int paragraph, String summary, ComparisonTableDetail table) {
        if (summary.isEmpty()) {
            return null;
        }
        return table == null ? scope.at(side.part, paragraph) : scope.table();
    }

    private void match(int a, int b, int weight) {
        left.record(a, b, weight);
        right.record(b, a, weight);
    }

    /** 纸张页码会随排版变化，书签使用实际段落；单侧缺失时落到最近有对应关系的段落。@author WangYunL */
    String sectionBookmark(int index, boolean original) {
        return (original ? left : right).books.paragraph(index);
    }

    void publish(ComparisonNavigation output, String oldFallback, String newFallback) {
        for (Item item : items) {
            if (item.original < 0 && item.revised >= 0) {
                item.original = right.near[item.revised];
            } else if (item.revised < 0 && item.original >= 0) {
                item.revised = left.near[item.original];
            }
        }
        items.sort(Comparator.comparingInt((Item i) -> i.original).thenComparingInt(i -> i.revised)
            .thenComparingInt(i -> i.oldOffset));
        WordNumberChanges numberChanges = new WordNumberChanges();
        for (Item item : items) {
            Map<String, String> entry = output.addChange(item.type, item.label, item.before, item.after,
                left.books.at(item.original, item.oldOffset), right.books.at(item.revised, item.newOffset),
                oldFallback, newFallback);
            // 文字片段和结构对象的原侧信息已在分配邻近定位段之前保存。@author WangYunL
            ComparisonNavigation.setOperation(entry, item.originalScope != null, item.revisedScope != null);
            ComparisonNavigation.addScopes(entry, item.originalScope, item.revisedScope);
            if (item.whitespaceOnly) {
                entry.put("whitespaceOnly", "true");
            }
            if (item.images != null) {
                output.addImages(entry, item.images);
            }
            if (item.table != null) {
                output.addTable(entry, item.table);
            }
            if (item.context != null) {
                output.addContext(entry, item.context);
                numberChanges.describe(entry, item.context);
            }
        }
        int stride = 1 + Math.max(left.text.size(), right.text.size()) / TARGET_ANCHORS;
        for (int i = 0; i < left.text.size(); i += stride) {
            int j = left.near[i];
            if (j >= 0) {
                output.addAnchor(left.books.paragraph(i), right.books.paragraph(j), matchedBodyAnchor(i, j));
            }
        }
        // 新增段落也能作为浏览的出发点；显式的精确匹配已排在近邻映射之前。@author WangYunL
        for (int j = 0; j < right.text.size(); j += stride) {
            int i = right.near[j];
            boolean hasForwardLink = i >= 0 && i % stride == 0 && left.near[i] == j;
            if (i >= 0 && !hasForwardLink) {
                output.addAnchor(left.books.paragraph(i), right.books.paragraph(j), matchedBodyAnchor(i, j));
            }
        }
        publishFormatting(output, oldFallback, newFallback);
        publishTableLayouts(output, oldFallback, newFallback);
    }

    /** 连续内容对齐只采纳经过保留文字互证的正文锚点。@author WangYunL */
    private boolean matchedBodyAnchor(int original, int revised) {
        if (scope != WordComparisonScope.BODY || left.match[original] != revised || right.match[revised] != original) {
            return false;
        }
        boolean retained = left.bits.get(original).isEmpty() && right.bits.get(revised).isEmpty();
        return retained && left.text.get(original).equals(right.text.get(revised));
    }

    /** 原有变更和联动书签先发布，确保原有核对进度继续指向同一批条目。@author WangYunL */
    private void publishFormatting(ComparisonNavigation output, String oldFallback, String newFallback) {
        List<WordFormatComparison.Change> changes = formatting.changes();
        changes.sort(Comparator.comparingInt((WordFormatComparison.Change item) -> item.originalParagraph)
            .thenComparingInt(item -> item.originalOffset));
        for (WordFormatComparison.Change item : changes) {
            String text = left.text.get(item.originalParagraph);
            String phrase = excerpt(text.substring(item.originalOffset, item.originalOffset + item.length));
            String label = left.label(item.originalParagraph, story) + " · " + phrase;
            Map<String, String> entry = output.addChange(ComparisonNavigation.FORMAT, label, item.delta.before, item.delta.after,
                left.books.at(item.originalParagraph, item.originalOffset), right.books.at(item.revisedParagraph, item.revisedOffset),
                oldFallback, newFallback);
            ComparisonNavigation.addScopes(entry, paragraphScope(left, item.originalParagraph), paragraphScope(right, item.revisedParagraph));
        }
    }

    /** 版式定位和网格窗口在既有书签之后生成，保留此前核对指纹。@author WangYunL */
    private void publishTableLayouts(ComparisonNavigation output, String oldFallback, String newFallback) {
        for (WordStructureDiff.Change change : tableLayouts) {
            Map<String, String> entry = output.addChange(change.kind, change.label, change.before, change.after,
                left.books.paragraph(change.originalParagraph), right.books.paragraph(change.revisedParagraph), oldFallback, newFallback);
            ComparisonNavigation.addScopes(entry, scope.table(), scope.table());
            output.addTable(entry, change.table);
        }
    }

    /** 链接书签在原有各类差异之后生成，原有定位与核对标识保持稳定。@author WangYunL */
    void publishLinks(ComparisonNavigation output, String oldFallback, String newFallback) {
        for (WordHyperlinkComparison.Change change : links.finish(left.near, right.near)) {
            Side side = change.originalSource() ? left : right;
            WordHyperlinkPart.Span span = change.source;
            String text = side.text.get(span.paragraph).substring(span.start, span.end);
            String label = change.kind + " · " + side.label(span.paragraph, story) + " · " + excerpt(text);
            Map<String, String> entry = output.addChange(ComparisonNavigation.HYPERLINK, label, change.before, change.after,
                left.books.at(change.originalParagraph, change.originalOffset), right.books.at(change.revisedParagraph, change.revisedOffset),
                oldFallback, newFallback);
            ComparisonNavigation.setOperation(entry, change.hasOriginalLink, change.hasRevisedLink);
            ComparisonNavigation.addScopes(entry, paragraphScope(left, change.originalOffset < 0 ? ABSENT : change.originalParagraph),
                paragraphScope(right, change.revisedOffset < 0 ? ABSENT : change.revisedParagraph));
        }
    }

    /** 对双向匹配且文字相同的段落核对列表设置，定位书签排在已有类别之后。@author WangYunL */
    void publishNumbering(ComparisonNavigation output, WordNumberingDefinitions original, WordNumberingDefinitions revised,
                          String oldFallback, String newFallback) {
        for (int i = 0; i < left.text.size(); i++) {
            int j = left.match[i];
            if (j < 0 || right.match[j] != i) {
                continue;
            }
            String text = left.text.get(i);
            if (text.isEmpty() || !text.equals(right.text.get(j))) {
                continue;
            }
            Map<String, String> before = original.profile(left.part.paragraphElement(i));
            Map<String, String> after = revised.profile(right.part.paragraphElement(j));
            if (before == null || after == null || before.equals(after)) {
                continue;
            }
            String kind = before.isEmpty() ? "新增列表" : after.isEmpty() ? "移除列表" : "列表设置变化";
            String label = kind + " · " + left.label(i, story) + " · " + excerpt(text);
            WordFormattingValues.Delta delta = numberingDelta(before, after);
            Map<String, String> entry = output.addChange(ComparisonNavigation.NUMBERING, label, delta.before, delta.after,
                left.books.paragraph(i), right.books.paragraph(j), oldFallback, newFallback);
            ComparisonNavigation.setOperation(entry, !before.isEmpty(), !after.isEmpty());
            ComparisonNavigation.addScopes(entry, paragraphScope(left, i), paragraphScope(right, j));
        }
    }

    private static WordFormattingValues.Delta numberingDelta(Map<String, String> before, Map<String, String> after) {
        Set<String> fields = new LinkedHashSet<>(before.keySet());
        fields.addAll(after.keySet());
        StringJoiner oldText = new StringJoiner("；");
        StringJoiner newText = new StringJoiner("；");
        for (String field : fields) {
            String oldValue = before.get(field);
            String newValue = after.get(field);
            if (!Objects.equals(oldValue, newValue)) {
                oldText.add(field + " " + numberingValue(oldValue));
                newText.add(field + " " + numberingValue(newValue));
            }
        }
        return new WordFormattingValues.Delta(before.isEmpty() ? "未应用列表" : oldText.toString(),
            after.isEmpty() ? "未应用列表" : newText.toString());
    }

    private static String numberingValue(String value) {
        return value == null || value.isEmpty() ? "无" : excerpt(value);
    }

    /** 批注保留原有书签顺序，独有批注在对侧使用已对齐的邻近正文。@author WangYunL */
    void publishComments(ComparisonNavigation output, WordCommentDefinitions original, WordCommentDefinitions revised,
                         String oldFallback, String newFallback) {
        if (original.isEmpty() && revised.isEmpty()) {
            return;
        }
        WordCommentComparison comparison = new WordCommentComparison(original, revised, left.part, right.part,
            left.text, right.text, left.match, right.match);
        for (WordCommentComparison.Change change : comparison.changes()) {
            WordCommentComparison.Placed before = change.original;
            WordCommentComparison.Placed after = change.revised;
            WordCommentComparison.Placed source = before == null ? after : before;
            Side side = before == null ? right : left;
            int index = source.start.paragraph;
            String label = change.kind + " · " + side.label(index, story) + " · " + excerpt(side.text.get(index));
            String oldBookmark = before == null ? left.books.paragraph(right.near[index]) :
                left.books.at(before.start.paragraph, before.start.offset);
            String newBookmark = after == null ? right.books.paragraph(left.near[index]) :
                right.books.at(after.start.paragraph, after.start.offset);
            Map<String, String> entry = output.addChange(ComparisonNavigation.COMMENT, label, change.describe(true), change.describe(false),
                oldBookmark, newBookmark, oldFallback, newFallback);
            ComparisonNavigation.setOperation(entry, before != null, after != null);
            ComparisonNavigation.addScopes(entry, paragraphScope(left, before == null ? ABSENT : before.start.paragraph),
                paragraphScope(right, after == null ? ABSENT : after.start.paragraph));
        }
    }

    /** 移动关系在已有差异之后发布，保留文字核对标识和原位标记顺序。@author WangYunL */
    void publishMoves(ComparisonNavigation output, boolean useIds) {
        WordParagraphMoves.Side original = new WordParagraphMoves.Side(left.part, left.text, left.bits, left.match, useIds);
        WordParagraphMoves.Side revised = new WordParagraphMoves.Side(right.part, right.text, right.bits, right.match, useIds);
        for (WordParagraphMoves.Pair pair : WordParagraphMoves.find(original, revised)) {
            String before = left.label(pair.original, story);
            String after = right.label(pair.revised, story);
            String summary = excerpt(left.text.get(pair.original));
            String label = before.equals(after) ? before + " · 相对顺序变化" : before + " → " + after;
            Map<String, String> entry = output.addChange(ComparisonNavigation.PARAGRAPH_MOVE, label, before + " · " + summary, after + " · " + summary,
                left.books.paragraph(pair.original), right.books.paragraph(pair.revised), null, null);
            ComparisonNavigation.addScopes(entry, scope, scope);
        }
    }

    /** 在文字标记与差异定位生成后补足仅由大纲使用的正文书签。@author WangYunL */
    void publishOutline(ComparisonNavigation output, WordFormattingStyles oldStyles, WordFormattingStyles newStyles) {
        WordComparisonOutline original = new WordComparisonOutline(left.part, left.text, oldStyles, left.books);
        WordComparisonOutline revised = new WordComparisonOutline(right.part, right.text, newStyles, right.books);
        original.pair(revised, left.match, this::matchedBodyAnchor);
        original.publish(output, true);
        revised.publish(output, false);
        for (Map<String, String> change : output.getChanges()) {
            chapter(change, "original", original, left.books);
            chapter(change, "revised", revised, right.books);
        }
        originalOutline = original;
        revisedOutline = revised;
    }

    /** 域定位在已有书签之后创建，正文域直接补齐各侧章节。@author WangYunL */
    void publishFields(ComparisonNavigation output, List<WordFieldInstruction> original, List<WordFieldInstruction> revised,
                       String oldFallback, String newFallback) {
        List<WordFieldComparison.Change> fields = WordFieldComparison.compare(original, revised, left.text, right.text, left.match, right.match);
        for (WordFieldComparison.Change change : fields) {
            WordFieldInstruction before = change.original;
            WordFieldInstruction after = change.revised;
            WordFieldInstruction source = before == null ? after : before;
            Side side = before == null ? right : left;
            String action = before == null ? "新增域" : after == null ? "删除域" : "域设置变化";
            String type = before == null || after == null || before.type.equals(after.type)
                ? source.labelType() : before.labelType() + " → " + after.labelType();
            String label = action + " · " + type + " · " + side.label(source.paragraph, story);
            String oldBookmark = before == null ? left.books.paragraph(right.near[source.paragraph])
                : left.books.at(before.paragraph, before.offset);
            String newBookmark = after == null ? right.books.paragraph(left.near[source.paragraph])
                : right.books.at(after.paragraph, after.offset);
            Map<String, String> entry = output.addChange(ComparisonNavigation.FIELD_CODE, label,
                before == null ? "" : before.describe(), after == null ? "" : after.describe(),
                oldBookmark, newBookmark, oldFallback, newFallback);
            ComparisonNavigation.setOperation(entry, before != null, after != null);
            ComparisonNavigation.addScopes(entry, paragraphScope(left, before == null ? ABSENT : before.paragraph),
                paragraphScope(right, after == null ? ABSENT : after.paragraph));
            attachChapters(entry);
        }
    }

    /** 控件书签使用各自的首个范围位置，缺失侧沿用已对齐段落。@author WangYunL */
    void publishControls(ComparisonNavigation output, List<Control> original, List<Control> revised,
                         String oldFallback, String newFallback) {
        List<WordContentControlComparison.Change> controls = WordContentControlComparison.compare(
            original, revised, left.text, right.text, left.match, right.match);
        for (WordContentControlComparison.Change change : controls) {
            Control before = change.original;
            Control after = change.revised;
            WordContentControlSettings oldSettings = before == null ? null : before.settings;
            WordContentControlSettings newSettings = after == null ? null : after.settings;
            Control source = before == null ? after : before;
            Side side = before == null ? right : left;
            String action = before == null ? "新增控件" : after == null ? "删除控件" : "控件设置变化";
            String description = source.settings.title.isEmpty() ? source.settings.tag : source.settings.title;
            String place = source.paragraph < 0 ? story : side.label(source.paragraph, story);
            String label = action + " · " + (description.isEmpty() ? "" : excerpt(description) + " · ")
                + place;
            Map<String, String> entry = output.addChange(ComparisonNavigation.CONTENT_CONTROL, label,
                WordContentControlSettings.describe(oldSettings, newSettings), WordContentControlSettings.describe(newSettings, oldSettings),
                controlBookmark(left, right, before, after), controlBookmark(right, left, after, before),
                oldFallback, newFallback);
            ComparisonNavigation.setOperation(entry, before != null, after != null);
            ComparisonNavigation.addScopes(entry, controlScope(left, before), controlScope(right, after));
            attachChapters(entry);
        }
    }

    private static String controlBookmark(Side side, Side other, Control actual, Control fallback) {
        if (actual != null) {
            return side.books.at(actual.paragraph, actual.offset);
        }
        return fallback == null || fallback.paragraph < 0 ? null : side.books.paragraph(other.near[fallback.paragraph]);
    }

    private WordComparisonScope controlScope(Side side, Control control) {
        if (control == null) {
            return null;
        }
        return control.paragraph < 0 ? scope : paragraphScope(side, control.paragraph);
    }

    private void attachChapters(Map<String, String> entry) {
        if (originalOutline != null && revisedOutline != null) {
            chapter(entry, "original", originalOutline, left.books);
            chapter(entry, "revised", revisedOutline, right.books);
        }
    }

    /** 只用确实发生变化的正文侧计算章节，单侧回退书签不参与归类。@author WangYunL */
    private static void chapter(Map<String, String> change, String side, WordComparisonOutline outline,
                                WordNavigationBookmarks books) {
        String scope = change.get(side + "Scope");
        if (!WordComparisonScope.BODY.key.equals(scope) && !WordComparisonScope.TABLE.key.equals(scope)) {
            return;
        }
        String heading = outline.chapter(books.position(change.get(side + "Bookmark")));
        if (heading != null) {
            change.put(side + "Chapter", heading);
        }
    }

    boolean changed(boolean original) {
        return (original ? left : right).books.changed();
    }

    private static int[] nearest(int[] exact, int targetCount) {
        int[] result = exact.clone();
        int next = ABSENT;
        int[] following = new int[result.length];
        for (int i = result.length - 1; i >= 0; i--) {
            if (exact[i] >= 0) {
                next = i;
            }
            following[i] = next;
        }
        int prior = ABSENT;
        for (int i = 0; i < result.length; i++) {
            if (exact[i] >= 0) {
                prior = i;
            } else {
                int after = following[i];
                int chosen = prior < 0 || (after >= 0 && after - i <= i - prior) ? after : prior;
                result[i] = chosen >= 0 ? exact[chosen] : Math.min(i, targetCount - 1);
            }
        }
        return result;
    }

    private static String excerpt(String text) {
        String line = text.replace('\n', ' ').replace('\t', ' ').trim();
        if (line.isEmpty()) {
            return "空白或换行";
        }
        if (line.codePointCount(0, line.length()) > SNIPPET) {
            return line.substring(0, line.offsetByCodePoints(0, SNIPPET)) + "…";
        }
        return line;
    }

    private static boolean whitespace(int codePoint) {
        return Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint) || codePoint == NEXT_LINE_CHARACTER;
    }

    /** 将连续标记按段落边界分项，跨文字游程的同一替换只返回一次。@author WangYunL */
    private static final class Cursor {
        final Side side;
        int paragraph;
        int offset;
        int lastKeptParagraph = ABSENT;
        int lastKeptEnd = ABSENT;

        Cursor(Side side) {
            this.side = side;
            advance(0);
        }

        boolean has() { return paragraph < side.text.size(); }
        String value() { return side.text.get(paragraph); }

        void advance(int count) {
            offset += count;
            while (has() && offset == value().length()) {
                paragraph++;
                offset = 0;
            }
        }

        void retain(int count) {
            lastKeptParagraph = paragraph;
            lastKeptEnd = offset + count;
            advance(count);
        }

        int unchangedLength() {
            int next = side.bits.get(paragraph).nextSetBit(offset);
            return (next < 0 ? value().length() : next) - offset;
        }

        List<Piece> consumeChanges() {
            List<Piece> pieces = new ArrayList<>();
            while (has() && side.bits.get(paragraph).get(offset)) {
                int end = side.bits.get(paragraph).nextClearBit(offset);
                String changed = value().substring(offset, end);
                boolean whitespaceOnly = changed.codePoints().allMatch(WordNavigationStory::whitespace)
                    && !side.part.hasLayoutBreak(paragraph, offset, end);
                pieces.add(new Piece(paragraph, offset, end, excerpt(changed), whitespaceOnly));
                advance(end - offset);
            }
            return pieces;
        }
    }

    /** 每个原文段落保存最有把握的对侧，优先采用实际匹配文本多的段落。@author WangYunL */
    private static final class Side {
        final WordMarkPart part;
        final List<String> text;
        final List<BitSet> bits;
        final int[] match;
        final int[] weights;
        final int[] groupStart;
        final List<Integer> groups;
        final WordNavigationBookmarks books;
        int[] near;

        Side(WordMarkPart part, List<BitSet> bits, String prefix) {
            this.part = part;
            this.bits = bits;
            text = part.texts();
            groups = part.groups();
            books = new WordNavigationBookmarks(part, prefix);
            match = new int[text.size()];
            Arrays.fill(match, ABSENT);
            weights = new int[text.size()];
            groupStart = new int[text.size()];
            for (int i = 0; i < text.size(); i++) {
                groupStart[i] = i > 0 && groups.get(i).equals(groups.get(i - 1)) ? groupStart[i - 1] : i;
            }
        }

        void record(int index, int other, int weight) {
            if (weight > weights[index]) {
                match[index] = other;
                weights[index] = weight;
            }
        }

        String label(int index, String story) {
            int first = groupStart[index];
            boolean tableRow = first != index || (index + 1 < text.size() && groupStart[index + 1] == first);
            if (tableRow && !text.get(first).trim().isEmpty()) {
                return "表格 · " + excerpt(text.get(first));
            }
            return story + "第 " + (index + 1) + " 段";
        }
    }

    /** 保存一项的源段落、字符位置和用于列表的短文本。@author WangYunL */
    private static final class Item {
        final String type;
        final String label;
        final String before;
        final String after;
        final int oldOffset;
        final int newOffset;
        int original;
        int revised;
        ComparisonNavigation.ImageSources images;
        ComparisonTableDetail table;
        ComparisonTextContext context;
        boolean whitespaceOnly;
        WordComparisonScope originalScope;
        WordComparisonScope revisedScope;

        Item(String type, String label, String before, String after, int oldParagraph, int newParagraph,
             int oldOffset, int newOffset) {
            this.type = type;
            this.label = label;
            this.before = before;
            this.after = after;
            this.original = oldParagraph;
            this.revised = newParagraph;
            this.oldOffset = oldOffset;
            this.newOffset = newOffset;
        }
    }

    /** 一侧一段中相连的修改，偏移与 DOCX 标色一致。@author WangYunL */
    private static final class Piece {
        final int paragraph;
        final int start;
        final int end;
        final String summary;
        final boolean whitespaceOnly;

        Piece(int paragraph, int start, int end, String summary, boolean whitespaceOnly) {
            this.paragraph = paragraph;
            this.start = start;
            this.end = end;
            this.summary = summary;
            this.whitespaceOnly = whitespaceOnly;
        }
    }
}
