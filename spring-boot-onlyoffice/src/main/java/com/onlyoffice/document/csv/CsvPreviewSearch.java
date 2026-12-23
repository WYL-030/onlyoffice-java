package com.onlyoffice.document.csv;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;

/** 表格查找和成品导出共用解析参数及匹配范围。@author WangYunL */
public final class CsvPreviewSearch {
    /** 搜索预览时使用的源文件编码，仅供内部处理，不写入 JSON。@author WangYunL 2026-12-23 */
    @JsonIgnore
    public final String encoding;
    @JsonIgnore
    public final String separator;
    @JsonIgnore
    public final boolean headings;
    private final String query;
    private final int column;

    public CsvPreviewSearch(JsonNode request) {
        JsonNode index = request.path("column");
        JsonNode keyword = request.path("query");
        if (!index.isIntegralNumber() || !index.canConvertToInt() || !keyword.isTextual()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择有效的列并输入查找文字");
        }
        column = index.intValue();
        query = keyword.asText();
        encoding = request.path("encoding").asText("UTF-8");
        separator = request.path("separator").asText("comma");
        headings = request.path("headings").asBoolean();
    }

    /**
     * 输出表头和查找时跳过首行互相独立，禁止将首条数据再次作为标题写入。
     * @param request 本次下载请求
     * @return 是否在命中记录前附加并冻结原表头
     * @author WangYunL
     * @since 2026-12-20
     */
    public boolean outputHeader(JsonNode request) {
        JsonNode value = request.path("includeHeader");
        if (value.isMissingNode()) {
            return headings;
        }
        boolean duplicateFirstRow = !headings && value.asBoolean();
        if (!value.isBoolean() || duplicateFirstRow) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请按本次查找的表头设置选择是否导出表头");
        }
        return value.booleanValue();
    }

    /**
     * 提取严格整数列号，复用 CSV 导入映射的范围及重复项检查。
     * @param request 本次下载请求
     * @param width 源文件总列数
     * @return 从源列到目标列的映射，未指定时为原顺序
     * @author WangYunL
     * @since 2026-12-20
     */
    public CsvExcelImportColumns outputColumns(JsonNode request, int width) {
        JsonNode order = request.path("columnOrder");
        if (order.isMissingNode()) {
            return CsvExcelImportColumns.read(null, width);
        }
        if (!order.isArray() || order.size() > width) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择文件范围内的列");
        }
        List<Integer> columns = new ArrayList<>(order.size());
        for (JsonNode item : order) {
            if (!item.isIntegralNumber() || !item.canConvertToInt()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "列号必须是整数");
            }
            columns.add(item.intValue());
        }
        return CsvExcelImportColumns.read(columns, width);
    }

    public List<Integer> matches(CsvExcelImportSource source) {
        return source.matchRecords(query, column, headings);
    }
}
