package com.onlyoffice.document.csv;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * 校验 CSV 查重和副本导出的解析参数、组合列及导出方式。
 *
 * @author WangYunL
 * @since 2026-12-19
 */
public final class CsvDuplicateRequest {
    private static final String DUPLICATES = "duplicates";
    private static final String UNIQUE = "unique";
    /** 重复行检查使用的源文件编码，仅供内部处理，不写入 JSON。@author WangYunL 2026-12-23 */
    @JsonIgnore
    public final String encoding;
    @JsonIgnore
    public final String separator;
    @JsonIgnore
    public final boolean headings;
    private final JsonNode columns;

    /**
     * 读取快速预览的 CSV 分列设置，列号待源文件解析后再校验。
     *
     * @param request 查重或导出请求正文
     * @throws ResponseStatusException 表头选项无效时返回 HTTP 400
     * @author WangYunL
     * @since 2026-12-19
     */
    public CsvDuplicateRequest(JsonNode request) {
        JsonNode header = request.path("headings");
        if (!header.isMissingNode() && !header.isBoolean()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请指定首行是否为表头");
        }
        headings = header.asBoolean();
        encoding = request.path("encoding").asText("UTF-8");
        separator = request.path("separator").asText("comma");
        columns = request.path("columns");
    }

    /**
     * 验证从 1 起算的列号并转为原始字段索引，保证每个键列只参与一次。
     *
     * @param width 整份 CSV 中最宽记录的字段数
     * @return 按用户选择顺序排列的零基列索引
     * @throws ResponseStatusException 列号缺失、重复、越界或类型无效时返回 HTTP 400
     * @author WangYunL
     * @since 2026-12-19
     */
    int[] columnIndices(int width) {
        if (!columns.isArray() || columns.isEmpty() || columns.size() > width) {
            throw invalidColumns();
        }
        boolean[] seen = new boolean[width];
        int[] indices = new int[columns.size()];
        for (int index = 0; index < indices.length; index++) {
            JsonNode field = columns.get(index);
            int column = field.intValue();
            if (!field.isIntegralNumber() || !field.canConvertToInt() || column < 1 || column > width || seen[column - 1]) {
                throw invalidColumns();
            }
            seen[column - 1] = true;
            indices[index] = column - 1;
        }
        return indices;
    }

    /**
     * 校验查重时的源版本并读取导出模式。
     *
     * @param request 含期望版本和导出模式的请求正文
     * @param fingerprint 本次解析的 CSV 版本
     * @return 导出重复组时为 true，导出去重副本时为 false
     * @throws ResponseStatusException 版本不一致时返回 HTTP 409，模式无效时返回 HTTP 400
     * @author WangYunL
     * @since 2026-12-19
     */
    public static boolean duplicatesOnly(JsonNode request, String fingerprint) {
        String expectedRevision = request.path("expectedRevision").textValue();
        if (!fingerprint.equals(expectedRevision)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "CSV 内容已更新，请重新查重后导出");
        }
        String mode = request.path("mode").textValue();
        if (!DUPLICATES.equals(mode) && !UNIQUE.equals(mode)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择导出重复组或去重副本");
        }
        return DUPLICATES.equals(mode);
    }

    /**
     * 统一生成查重列选择错误提示。
     *
     * @return 列号无效的 HTTP 400 异常
     * @author WangYunL
     * @since 2026-12-19
     */
    private static ResponseStatusException invalidColumns() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "至少选择一列，查重列号必须在 CSV 列范围内且不能重复");
    }
}
