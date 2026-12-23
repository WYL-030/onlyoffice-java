package com.onlyoffice.editor.comparison;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.editor.EditorSessions;
import com.onlyoffice.editor.MarkedComparisonPreviews;
import com.onlyoffice.word.comparison.ComparisonNavigation;
import com.onlyoffice.word.comparison.ComparisonTableDetail;
import com.onlyoffice.word.comparison.ComparisonTableGroup;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.List;

/** 从已授权的对比清单中读取表格结构、版式或单元格文字差异的网格。@author WangYunL */
@Service
class ComparisonTablePreview {
    private static final String REVISED = "revised";
    private final MarkedComparisonPreviews marked;

    ComparisonTablePreview(MarkedComparisonPreviews marked) {
        this.marked = marked;
    }

    ComparisonTableDetail.Window table(EditorSessions.PreviewPair sources, JsonNode request) throws IOException {
        int originalRow = coordinate(request.path("originalRow"));
        int originalColumn = coordinate(request.path("originalColumn"));
        int revisedRow = coordinate(request.path("revisedRow"));
        int revisedColumn = coordinate(request.path("revisedColumn"));
        String change = changeId(request);
        ComparisonNavigation navigation = marked.markedFiles(sources).manifest;
        ComparisonTableDetail table = requireTable(navigation, change);
        if (!table.isText()) {
            return table.window(originalRow, originalColumn, revisedRow, revisedColumn);
        }
        ComparisonTableGroup group = group(navigation, request.path("scopeChangeId"), change);
        JsonNode highlight = request.path("highlightAll");
        if (!highlight.isMissingNode() && !highlight.isBoolean()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "表内高亮选项必须为布尔值");
        }
        return table.window(originalRow, originalColumn, revisedRow, revisedColumn, group, highlight.asBoolean(false));
    }

    /** 表格导出与对照窗口按相同的差异编号读取，行列分页不影响结果。@author WangYunL */
    List<List<String>> exportRows(EditorSessions.PreviewPair sources, JsonNode request) throws IOException {
        String side = request.path("side").asText("");
        boolean original = "original".equals(side);
        if (!original && !REVISED.equals(side)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择要导出的表格侧边");
        }
        String change = changeId(request);
        ComparisonNavigation navigation = marked.markedFiles(sources).manifest;
        return requireTable(navigation, change).exportRows(original);
    }

    /** 工作簿取同一条差异的两侧表格，权限仍由比较快照入口验证。@author WangYunL */
    byte[] exportWorkbook(EditorSessions.PreviewPair sources, JsonNode request) throws IOException {
        String change = changeId(request);
        JsonNode highlight = request.path("markCurrent");
        if (!highlight.isMissingNode() && !highlight.isBoolean()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "表格导出标记须为布尔值");
        }
        JsonNode highlightAll = request.path("highlightAll");
        if (!highlightAll.isMissingNode() && !highlightAll.isBoolean()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "表内高亮选项必须为布尔值");
        }
        ComparisonNavigation navigation = marked.markedFiles(sources).manifest;
        ComparisonTableDetail table = requireTable(navigation, change);
        boolean all = highlightAll.asBoolean(false);
        if (all && !table.isText()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "表内全部标记仅适用于文字差异");
        }
        boolean marked = highlight.asBoolean(false);
        ComparisonTableGroup selected = all && marked ? group(navigation, request.path("scopeChangeId"), change) : null;
        return table.exportWorkbook(marked, selected);
    }

    private static String changeId(JsonNode request) {
        String change = request.path("changeId").asText("");
        if (change.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择需要对照的表格或文字差异");
        }
        return change;
    }

    private static ComparisonTableDetail requireTable(ComparisonNavigation navigation, String change) {
        ComparisonTableDetail table = navigation.table(change);
        if (table == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "该差异没有可对照的表格");
        }
        return table;
    }

    /** 表内切换不得跨到首次打开的两侧表格范围以外。@author WangYunL */
    private static ComparisonTableGroup group(ComparisonNavigation navigation, JsonNode requestedScope, String change) {
        String id = requestedScope.isMissingNode() ? change : requestedScope.asText("");
        ComparisonTableDetail anchor = navigation.table(id);
        if (anchor == null || !anchor.isText()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "表内差异范围无效，请重新打开对照");
        }
        ComparisonTableGroup group = ComparisonTableGroup.from(navigation, anchor);
        if (!group.contains(change)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "所选差异不属于当前表格范围");
        }
        return group;
    }

    private int coordinate(JsonNode node) {
        if (node.isMissingNode()) {
            return 0;
        }
        if (!node.isIntegralNumber() || !node.canConvertToInt() || node.asInt() < 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "表格行列起点须为正整数");
        }
        return node.asInt();
    }
}
