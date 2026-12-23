package com.onlyoffice.word.comparison;

import com.onlyoffice.word.xml.WordComparisonScope;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 随同一对只读标记副本产生的差异清单和两侧对应书签。@author WangYunL */
public final class ComparisonNavigation {
    public static final String FORMAT = "format";
    public static final String TABLE_LAYOUT = "table-layout";
    public static final String PAGE_LAYOUT = "page-layout";
    public static final String HYPERLINK = "hyperlink";
    public static final String NUMBERING = "numbering";
    public static final String COMMENT = "comment";
    public static final String PARAGRAPH_MOVE = "paragraph-move";
    public static final String FIELD_CODE = "field-code";
    public static final String CONTENT_CONTROL = "content-control";
    private static final int MAX_CHANGES = 10000;
    private static final int MAX_ANCHORS = 40000;
    private static final String ID = "id";
    private static final String OPERATION = "operation";
    private static final String MODIFIED = "modified";
    private final List<Map<String, String>> changes = new ArrayList<>();
    private final List<Map<String, String>> fieldChanges = new ArrayList<>();
    private final List<Map<String, String>> controlChanges = new ArrayList<>();
    private final List<Map<String, String>> anchors = new ArrayList<>();
    private final List<Map<String, Object>> originalOutline = new ArrayList<>();
    private final List<Map<String, Object>> revisedOutline = new ArrayList<>();
    private final Map<String, ImageSources> images = new HashMap<>(16);
    private final Map<String, ComparisonTableDetail> tables = new HashMap<>(16);
    private final Map<String, ComparisonTextContext> contexts = new HashMap<>(16);
    private int standardCount;
    private int formatCount;
    private int layoutCount;
    private int pageCount;
    private int hyperlinkCount;
    private int numberingCount;
    private int commentCount;
    private int paragraphMoveCount;
    private int fieldCount;
    private int controlCount;

    public List<Map<String, String>> getChanges() {
        return Collections.unmodifiableList(changes);
    }

    public List<Map<String, String>> getAnchors() {
        return Collections.unmodifiableList(anchors);
    }

    public Map<String, List<Map<String, Object>>> getOutline() {
        Map<String, List<Map<String, Object>>> outline = new LinkedHashMap<>(4);
        outline.put("original", Collections.unmodifiableList(originalOutline));
        outline.put("revised", Collections.unmodifiableList(revisedOutline));
        return outline;
    }

    /** 大纲不占差异序号，标题保留各侧自己的层级和原位书签。@author WangYunL */
    void addHeading(boolean original, String title, int level, String left, String right) {
        Map<String, Object> heading = new LinkedHashMap<>(6);
        heading.put("title", title);
        heading.put("level", level);
        heading.put("originalBookmark", left);
        heading.put("revisedBookmark", right);
        (original ? originalOutline : revisedOutline).add(heading);
    }

    void addAnchor(String original, String revised, boolean matched) {
        if (anchors.size() >= MAX_ANCHORS) {
            throw limit();
        }
        Map<String, String> entry = bookmarks(original, revised);
        if (matched) {
            entry.put("matched", "true");
        }
        anchors.add(entry);
    }

    Map<String, String> addChange(String type, String label, String before, String after, String original, String revised,
                                  String oldFallback, String newFallback) {
        if (changes.size() + fieldChanges.size() + controlChanges.size() >= MAX_CHANGES) {
            throw limit();
        }
        Map<String, String> entry = bookmarks(original == null ? oldFallback : original, revised == null ? newFallback : revised);
        if (oldFallback != null) {
            entry.put("originalFallbackBookmark", oldFallback);
        }
        if (newFallback != null) {
            entry.put("revisedFallbackBookmark", newFallback);
        }
        entry.put(ID, nextId(type));
        entry.put("type", type);
        entry.put(OPERATION, MODIFIED);
        entry.put("label", label);
        entry.put("before", before);
        entry.put("after", after);
        if (FIELD_CODE.equals(type)) {
            fieldChanges.add(entry);
        } else if (CONTENT_CONTROL.equals(type)) {
            controlChanges.add(entry);
        } else {
            changes.add(entry);
        }
        return entry;
    }

    /** 域代码在所有原有差异后发布，既有差异原序号继续有效。@author WangYunL */
    void appendFieldChanges() {
        changes.addAll(fieldChanges);
        fieldChanges.clear();
    }

    /** 控件追加在域代码之后，之前各类差异的可见序号不随新增类型移动。@author WangYunL */
    void appendControlChanges() {
        changes.addAll(controlChanges);
        controlChanges.clear();
    }

    /** 跨正文及各文档部位归组，响应仅增加同次比较的组标识。@author WangYunL */
    void annotateRepeatedTextChanges() {
        WordRepeatedTextChanges.annotate(changes, contexts);
    }

    /** 使用真实两侧是否存在区分新增、删除和修改，回退书签不参与判定。@author WangYunL */
    static void setOperation(Map<String, String> entry, boolean hasOriginal, boolean hasRevised) {
        if (hasOriginal != hasRevised) {
            entry.put(OPERATION, hasOriginal ? "removed" : "added");
        }
    }

    /** 保留各侧真实差异所在位置，回退书签继续只用于定位。@author WangYunL */
    static void addScopes(Map<String, String> entry, WordComparisonScope original, WordComparisonScope revised) {
        if (original != null) {
            entry.put("originalScope", original.key);
        }
        if (revised != null) {
            entry.put("revisedScope", revised.key);
        }
    }

    /** 新类别的编号独立，既有差异编号不随表格版式变化调整。@author WangYunL */
    private String nextId(String type) {
        switch (type) {
            case FORMAT: return "format-" + ++formatCount;
            case TABLE_LAYOUT: return "table-layout-" + ++layoutCount;
            case PAGE_LAYOUT: return "page-layout-" + ++pageCount;
            case HYPERLINK: return "hyperlink-" + ++hyperlinkCount;
            case NUMBERING: return "numbering-" + ++numberingCount;
            case COMMENT: return "comment-" + ++commentCount;
            case PARAGRAPH_MOVE: return "paragraph-move-" + ++paragraphMoveCount;
            case FIELD_CODE: return FIELD_CODE + "-" + ++fieldCount;
            case CONTENT_CONTROL: return CONTENT_CONTROL + "-" + ++controlCount;
            default: return "change-" + ++standardCount;
        }
    }

    /** 浏览器只获得两侧图片类型，归档条目由同一次比较的专用接口读取。@author WangYunL */
    void addImages(Map<String, String> entry, ImageSources sources) {
        images.put(entry.get(ID), sources);
        entry.put("originalImageKind", imageKind(sources.original));
        entry.put("revisedImageKind", imageKind(sources.revised));
    }

    /** 只有已配对的内嵌图片才具有可用于取件的 ZIP 条目。@author WangYunL */
    public String imagePart(String changeId, boolean fromOriginal) {
        ImageSources pair = images.get(changeId);
        if (pair == null) {
            return null;
        }
        WordStructureMedia.Source source = fromOriginal ? pair.original : pair.revised;
        return source == null ? null : source.zipEntry;
    }

    /** 表格网格不随差异清单传输，浏览器按需要再加载相应窗口。@author WangYunL */
    void addTable(Map<String, String> entry, ComparisonTableDetail detail) {
        tables.put(entry.get(ID), detail);
        entry.put("tablePreview", "available");
    }

    public ComparisonTableDetail table(String changeId) {
        return tables.get(changeId);
    }

    /** 清单只公布可取件状态，段落前后文随当前比较按需读取。@author WangYunL */
    void addContext(Map<String, String> entry, ComparisonTextContext context) {
        contexts.put(entry.get(ID), context);
        entry.put("textContext", "available");
    }

    public ComparisonTextContext context(String changeId) {
        return contexts.get(changeId);
    }

    private static String imageKind(WordStructureMedia.Source source) {
        if (source == null) {
            return "missing";
        }
        if (source.zipEntry == null) {
            return "external";
        }
        return source.fallback ? "fallback" : "embedded";
    }

    /** 保留两份输入包中的真实图片引用，路径不进入比较清单的响应结构。@author WangYunL */
    static final class ImageSources {
        final WordStructureMedia.Source original;
        final WordStructureMedia.Source revised;

        ImageSources(WordStructureMedia.Source original, WordStructureMedia.Source revised) {
            this.original = original;
            this.revised = revised;
        }
    }

    private static Map<String, String> bookmarks(String original, String revised) {
        Map<String, String> entry = new LinkedHashMap<>();
        entry.put("originalBookmark", original);
        entry.put("revisedBookmark", revised);
        return entry;
    }

    private static ResponseStatusException limit() {
        return new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "文档差异或定位点过多，可切换修订视图查看");
    }
}
