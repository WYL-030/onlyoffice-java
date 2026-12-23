package com.onlyoffice.word.comparison;

import com.onlyoffice.word.comparison.WordStructureLayout.Cell;
import com.onlyoffice.word.comparison.WordStructureLayout.Image;
import com.onlyoffice.word.comparison.WordStructureLayout.Row;
import com.onlyoffice.word.comparison.WordStructureLayout.Table;
import com.onlyoffice.word.xml.WordMarkPart;

import org.apache.commons.compress.archivers.zip.ZipFile;
import org.w3c.dom.Document;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.ToIntFunction;

/** 将真实图片和表格结构的差异加入文字导航清单，定位使用各侧段落序号。@author WangYunL */
public final class WordStructureDiff {
    private static final String IMAGE = "image";
    private static final String TABLE = "table";
    private static final int MISSING = -1;
    private static final int VOTE_CAPACITY = 4;
    private WordStructureDiff() { }

    /** 一个有左右段落位置的结构变化；缺失侧由导航使用最近的内容锚点。@author WangYunL */
    static final class Change {
        final String kind;
        final String label;
        final int originalParagraph;
        final int revisedParagraph;
        final String before;
        final String after;
        final ComparisonNavigation.ImageSources images;
        ComparisonTableDetail table;

        Change(String kind, String label, int original, int revised, String before, String after) {
            this(kind, label, original, revised, before, after, null);
        }

        Change(String kind, String label, int original, int revised, String before, String after,
               ComparisonNavigation.ImageSources images) {
            this.kind = kind;
            this.label = label;
            this.originalParagraph = original;
            this.revisedParagraph = revised;
            this.before = before;
            this.after = after;
            this.images = images;
        }
    }

    /** 同一输入文件的各正文故事复用媒体摘要。@author WangYunL */
    static final class Reader {
        private final WordStructureMedia media;
        Reader(ZipFile archive) {
            this.media = new WordStructureMedia(archive);
        }
        Part read(String partName, Document story, Document relationships) throws IOException {
            return new Part(new WordStructureLayout(partName, story, relationships, media));
        }
    }

    /** 保存部件内的对象清单，调用方无须感知各类 OOXML 网格属性。@author WangYunL */
    static final class Part {
        final WordStructureLayout layout;
        Part(WordStructureLayout layout) {
            this.layout = layout;
        }

        /** 通过原始 Word 段落定位单元格，未取到真实节点时不推断表格坐标。@author WangYunL */
        Cell cellAt(WordMarkPart part, int paragraph) {
            return paragraph >= 0 && paragraph < part.paragraphCount()
                ? layout.cellsByParagraph.get(part.paragraphElement(paragraph)) : null;
        }
    }

    public static String relationshipsPath(String name) {
        if (name == null) {
            return null;
        }
        int slash = name.lastIndexOf('/') + 1;
        return name.substring(0, slash) + "_rels/" + name.substring(slash) + ".rels";
    }

    static List<Change> compare(Part original, Part revised, int[] oldToNew) {
        WordStructureLayout left = original.layout;
        WordStructureLayout right = revised.layout;
        List<Change> changes = new ArrayList<>();
        compareImages(left, right, oldToNew, changes);
        List<Pair> tables = align(left.tables, right.tables, table -> table.key(),
            table -> tableMatch(table, right, oldToNew));
        for (Pair p : tables) {
            Table a = at(left.tables, p.original);
            Table b = at(right.tables, p.revised);
            if (a == null || b == null) {
                changes.add(tableChange(a == null ? "新增表格" : "删除表格",
                    a == null ? MISSING : a.first, b == null ? MISSING : b.first,
                    tableName(a), tableName(b), ComparisonTableDetail.whole(a, b)));
            } else {
                compareTable(a, b, right, oldToNew, changes);
            }
        }
        return changes;
    }

    private static void compareImages(WordStructureLayout left, WordStructureLayout right, int[] map, List<Change> result) {
        List<List<Image>> a = byParagraph(left.images);
        List<List<Image>> b = byParagraph(right.images);
        Map<Integer, Integer> target = new HashMap<>(b.size());
        for (int i = 0; i < b.size(); i++) {
            target.put(b.get(i).get(0).paragraph, i);
        }
        List<Pair> groups = align(a, b, group -> group.get(0).key,
            group -> target.getOrDefault(mapped(map, group.get(0).paragraph), MISSING));
        for (Pair pair : groups) {
            List<Image> before = pair.original < 0 ? Collections.emptyList() : a.get(pair.original);
            List<Image> after = pair.revised < 0 ? Collections.emptyList() : b.get(pair.revised);
            List<Pair> images = align(before, after, image -> image.key, ignored -> MISSING);
            for (Pair ip : images) {
                Image old = at(before, ip.original);
                Image next = at(after, ip.revised);
                String label = imageChange(old, next, map);
                if (label != null) {
                    ComparisonNavigation.ImageSources imagesForChange = new ComparisonNavigation.ImageSources(
                        old == null ? null : old.source, next == null ? null : next.source);
                    result.add(new Change(IMAGE, label, old == null ? MISSING : old.paragraph,
                        next == null ? MISSING : next.paragraph, imageName(old), imageName(next), imagesForChange));
                }
            }
        }
    }

    private static String imageChange(Image old, Image next, int[] map) {
        if (old == null) {
            return "新增图片";
        }
        if (next == null) {
            return "删除图片";
        }
        if (!old.key.equals(next.key)) {
            return old.key.startsWith("link:") && next.key.startsWith("link:") ? "图片链接已更改" : "图片已替换";
        }
        int corresponding = mapped(map, old.paragraph);
        return corresponding >= 0 && corresponding != next.paragraph ? "图片位置变化" : null;
    }

    private static List<List<Image>> byParagraph(List<Image> images) {
        List<List<Image>> groups = new ArrayList<>();
        List<Image> last = null;
        for (Image image : images) {
            if (last == null || last.get(0).paragraph != image.paragraph) {
                last = new ArrayList<>();
                groups.add(last);
            }
            last.add(image);
        }
        return groups;
    }

    private static int tableMatch(Table table, WordStructureLayout target, int[] map) {
        Map<Integer, Integer> votes = new HashMap<>(VOTE_CAPACITY);
        for (Row row : table.rows) {
            vote(row, target, map, location -> location.table.index, votes);
        }
        return most(votes);
    }

    private static int rowMatch(Row row, Table other, WordStructureLayout target, int[] map) {
        Map<Integer, Integer> votes = new HashMap<>(VOTE_CAPACITY);
        vote(row, target, map, location -> location.table == other ? location.row.index : MISSING, votes);
        return most(votes);
    }

    private static void vote(Row row, WordStructureLayout target, int[] map, ToIntFunction<Cell> id,
                             Map<Integer, Integer> counts) {
        for (Cell c : row.cells) {
            for (int p : c.paragraphs) {
                int index = mapped(map, p);
                Cell cell = index < 0 || index >= target.locations.size() ? null : target.locations.get(index);
                if (cell != null) {
                    int value = id.applyAsInt(cell);
                    if (value >= 0) {
                        counts.put(value, counts.getOrDefault(value, 0) + 1);
                    }
                }
            }
        }
    }

    private static int most(Map<Integer, Integer> counts) {
        int index = MISSING;
        int max = 0;
        for (Map.Entry<Integer, Integer> entry : counts.entrySet()) {
            boolean earlierTie = entry.getValue() == max && entry.getKey() < index;
            if (entry.getValue() > max || earlierTie) {
                index = entry.getKey();
                max = entry.getValue();
            }
        }
        return index;
    }

    private static int mapped(int[] map, int index) {
        return map == null || index < 0 || index >= map.length ? MISSING : map[index];
    }

    private static String imageName(Image a) { return a == null ? "" : "图片 " + (a.index + 1); }
    private static String tableName(Table a) { return a == null ? "" : "表格 " + (a.index + 1); }

    private static Change tableChange(String label, int original, int revised, String before, String after,
                                      ComparisonTableDetail detail) {
        Change change = new Change(TABLE, label, original, revised, before, after);
        change.table = detail;
        return change;
    }

    private static void compareTable(Table a, Table b, WordStructureLayout right, int[] map, List<Change> changes) {
        WordTableLayoutComparison.GridWidths widths = WordTableLayoutComparison.table(a, b, changes);
        List<Pair> rows = align(a.rows, b.rows, Row::key, row -> rowMatch(row, b, right, map));
        if (a.rows.size() != b.rows.size()) {
            int gap = firstGap(rows);
            int originalFocus = rowIndex(a, rows, gap, true);
            int revisedFocus = rowIndex(b, rows, gap, false);
            ComparisonTableDetail detail = ComparisonTableDetail.rows(a, b, unmatched(rows, true), unmatched(rows, false),
                originalFocus, revisedFocus);
            changes.add(tableChange("表格行数变化", rowPosition(a, originalFocus), rowPosition(b, revisedFocus),
                tableName(a) + " · " + a.rows.size() + " 行", tableName(b) + " · " + b.rows.size() + " 行", detail));
        }
        int ac = a.columns();
        int bc = b.columns();
        if (ac != bc) {
            changes.add(tableChange("表格列数变化", a.first, b.first, tableName(a) + " · " + ac + " 列",
                tableName(b) + " · " + bc + " 列", ComparisonTableDetail.columns(a, b)));
        }
        Set<String> previous = Collections.emptySet();
        for (Pair pair : rows) {
            Row old = at(a.rows, pair.original);
            Row next = at(b.rows, pair.revised);
            if (old == null || next == null) {
                previous = Collections.emptySet();
            } else {
                WordTableLayoutComparison.row(old, next, changes);
                previous = mergeChanges(old, next, right, map, previous, changes, widths);
            }
        }
    }

    private static Set<Integer> unmatched(List<Pair> pairs, boolean original) {
        Set<Integer> result = new HashSet<>(Math.min(pairs.size(), 16));
        for (Pair pair : pairs) {
            int index = original ? pair.original : pair.revised;
            int other = original ? pair.revised : pair.original;
            if (index >= 0 && other < 0) {
                result.add(index);
            }
        }
        return result;
    }

    private static int rowPosition(Table table, int index) {
        return index < 0 ? table.first : table.rows.get(index).first();
    }

    private static int rowIndex(Table table, List<Pair> rows, int gap, boolean original) {
        for (int i = gap; i < rows.size(); i++) {
            int index = original ? rows.get(i).original : rows.get(i).revised;
            if (index >= 0) {
                return index;
            }
        }
        return table.rows.size() - 1;
    }

    private static int firstGap(List<Pair> pairs) {
        for (int i = 0; i < pairs.size(); i++) {
            Pair pair = pairs.get(i);
            if (pair.original < 0 || pair.revised < 0) {
                return i;
            }
        }
        return 0;
    }

    /** 保留同表内各个独立合并区域，连续纵向合并只在首个变更行提示一次。@author WangYunL */
    private static Set<String> mergeChanges(Row left, Row right, WordStructureLayout target, int[] map,
                                            Set<String> previous, List<Change> changes, WordTableLayoutComparison.GridWidths widths) {
        Set<String> vertical = new HashSet<>(left.cells.size());
        List<Pair> cells = align(left.cells, right.cells, cell -> cell.text.toString(),
            cell -> matchingCell(cell, target, map, right));
        boolean horizontalStarted = false;
        for (Pair pair : cells) {
            Cell a = at(left.cells, pair.original);
            Cell b = at(right.cells, pair.revised);
            if (!mergeChanged(a, b)) {
                if (a != null && b != null) {
                    WordTableLayoutComparison.cell(a, b, widths, changes);
                }
                horizontalStarted = false;
                continue;
            }
            String range = (a == null ? MISSING : a.start) + "/" + (b == null ? MISSING : b.start);
            boolean v = (a != null && a.vertical != 0) || (b != null && b.vertical != 0);
            boolean h = (a != null && a.horizontal != 0) || (b != null && b.horizontal != 0);
            boolean continuing = (a != null && a.vertical < 0) || (b != null && b.vertical < 0);
            boolean hContinue = (a != null && a.horizontal < 0) || (b != null && b.horizontal < 0);
            boolean continuedAbove = continuing && previous.contains(range);
            boolean continuedLeft = hContinue && horizontalStarted;
            if (!continuedAbove && !continuedLeft) {
                changes.add(tableChange("单元格合并方式变化",
                    a == null ? left.first() : a.first(), b == null ? right.first() : b.first(),
                    cellName(a), cellName(b), ComparisonTableDetail.merge(left, right, a, b)));
            }
            if (v) {
                vertical.add(range);
            }
            horizontalStarted = h;
        }
        return vertical;
    }

    private static int matchingCell(Cell cell, WordStructureLayout target, int[] map, Row other) {
        for (int paragraph : cell.paragraphs) {
            int n = mapped(map, paragraph);
            Cell found = n < 0 || n >= target.locations.size() ? null : target.locations.get(n);
            if (found != null && found.row == other) {
                return found.index;
            }
        }
        return MISSING;
    }

    private static boolean mergeChanged(Cell a, Cell b) {
        if (a == null) {
            return b.merged();
        }
        return b == null ? a.merged() : !a.sameMerge(b);
    }

    private static String cellName(Cell cell) {
        return cell == null ? "" : tableName(cell.table) + " · 第 " + (cell.row.index + 1) + " 行第 " + (cell.start + 1) + " 列";
    }

    private static <T> T at(List<T> items, int index) {
        return index < 0 ? null : items.get(index);
    }

    /** 优先使用内容对齐器提供的位置，其余区间按对象签名寻找共同对象。@author WangYunL */
    private static <T> List<Pair> align(List<T> a, List<T> b, Function<T, String> key, ToIntFunction<T> anchor) {
        List<Pair> pairs = new ArrayList<>();
        int i = 0;
        int j = 0;
        for (int old = 0; old < a.size(); old++) {
            int next = anchor.applyAsInt(a.get(old));
            if (next >= j && next < b.size()) {
                exact(a, b, i, old, j, next, key, pairs);
                pairs.add(new Pair(old, next));
                i = old + 1;
                j = next + 1;
            }
        }
        exact(a, b, i, a.size(), j, b.size(), key, pairs);
        return pairs;
    }

    private static <T> void exact(List<T> a, List<T> b, int from, int to, int start, int end,
                                  Function<T, String> key, List<Pair> pairs) {
        Map<String, ArrayDeque<Integer>> positions = new HashMap<>(end - start);
        for (int j = start; j < end; j++) {
            String value = key.apply(b.get(j));
            if (!value.isEmpty()) {
                positions.computeIfAbsent(value, ignored -> new ArrayDeque<>()).addLast(j);
            }
        }
        for (int i = from; i < to; i++) {
            ArrayDeque<Integer> queue = positions.get(key.apply(a.get(i)));
            if (queue == null) {
                continue;
            }
            while (!queue.isEmpty() && queue.peekFirst() < start) {
                queue.removeFirst();
            }
            if (!queue.isEmpty()) {
                int j = queue.removeFirst();
                positional(from, i, start, j, pairs);
                pairs.add(new Pair(i, j));
                from = i + 1;
                start = j + 1;
            }
        }
        positional(from, to, start, end, pairs);
    }

    private static void positional(int i, int endA, int j, int endB, List<Pair> pairs) {
        while (i < endA || j < endB) {
            int left = i < endA ? i++ : MISSING;
            int right = j < endB ? j++ : MISSING;
            pairs.add(new Pair(left, right));
        }
    }

    /** 结构清单内的一对顺序索引。@author WangYunL */
    private static final class Pair {
        final int original;
        final int revised;
        Pair(int original, int revised) {
            this.original = original;
            this.revised = revised;
        }
    }
}
