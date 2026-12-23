package com.onlyoffice.document.template;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.batch.DocumentBatchArchive;
import com.onlyoffice.document.storage.BlankOfficeFiles;
import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.word.creation.WordXmlCharacters;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** 先核对整批名称、行号和字段值，再允许写入文件库。@author WangYunL */
final class TemplateMergeRequest {
    static final int MAX_VALUE = 2000;
    private static final int MAX_EXCEL_ROW = 1048576;
    private static final int MAX_VALUE_CHARS = 260000;
    private static final Pattern ID = Pattern.compile("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}");
    private final String operationId;
    private final List<RowData> rows;
    private final boolean csv;

    private TemplateMergeRequest(String operationId, List<RowData> rows, boolean csv) {
        this.operationId = operationId;
        this.rows = rows;
        this.csv = csv;
    }

    static TemplateMergeRequest parse(JsonNode request, List<String> fields) {
        if (fields.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "模板中没有可填充的字段，请添加 {{字段名}}");
        }
        String operationId = request.path("operationId").asText();
        if (!ID.matcher(operationId).matches()) {
            throw invalid("批量生成操作标识无效");
        }
        JsonNode input = request.path("rows");
        if (!input.isArray() || input.isEmpty() || input.size() > DocumentBatchArchive.MAX_FILES) {
            throw invalid("请选择 1 至 " + DocumentBatchArchive.MAX_FILES + " 行数据");
        }
        boolean csv = csvSource(request.path("sourceType"));
        List<RowData> rows = new ArrayList<>(input.size());
        Set<String> names = new HashSet<>(input.size());
        Set<Integer> numbers = new HashSet<>(input.size());
        int characters = 0;
        for (JsonNode row : input) {
            JsonNode number = row.path("row");
            if (!number.isIntegralNumber() || !number.canConvertToInt()) {
                throw invalid("生成清单应包含实际来源行号");
            }
            int excel = number.asInt();
            if (excel < 2 || excel > MAX_EXCEL_ROW || !numbers.add(excel)) {
                throw invalid("生成清单的行号无效或重复");
            }
            String name = BlankOfficeFiles.fileName(row.path("name").asText(""), DocumentFormat.DOCX);
            if (!names.add(name.toLowerCase(Locale.ROOT))) {
                throw invalid("本次生成的文件名重复，请修改命名方式");
            }
            Map<String, String> values = parseValues(row.path("values"), fields, excel);
            characters += values.values().stream().mapToInt(String::length).sum();
            if (characters > MAX_VALUE_CHARS) {
                throw invalid("本次填写的文字过多，请减少所选数据行");
            }
            rows.add(new RowData(excel, name, values));
        }
        return new TemplateMergeRequest(operationId, rows, csv);
    }

    private static boolean csvSource(JsonNode value) {
        if (value.isMissingNode() || DocumentFormat.XLSX.extension().equals(value.asText())) {
            return false;
        }
        if (DocumentFormat.CSV.extension().equals(value.asText())) {
            return true;
        }
        throw invalid("请选择有效的批量生成来源格式");
    }

    private static Map<String, String> parseValues(JsonNode data, List<String> fields, int excel) {
        if (!data.isObject() || data.size() != fields.size()) {
            throw invalid("第 " + excel + " 行的数据与模板字段不一致");
        }
        Map<String, String> values = new LinkedHashMap<>(fields.size());
        for (String field : fields) {
            JsonNode cell = data.path(field);
            String value = cell.asText();
            if (!cell.isTextual() || value.length() > MAX_VALUE || !value.codePoints().allMatch(WordXmlCharacters::allows)) {
                throw invalid("第 " + excel + " 行、“" + field + "”字段缺少有效值或值过长");
            }
            values.put(field, value);
        }
        return values;
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    String operationId() {
        return operationId;
    }

    List<RowData> rows() {
        return rows;
    }

    /** 清单区分 Excel 工作表行和 CSV 逻辑记录。@author WangYunL */
    String sourceRowLabel() {
        return csv ? "CSV 记录号" : "Excel 行号";
    }

    /** 通过校验的一行纯文本、结果名称和源行号。@author WangYunL */
    static final class RowData {
        final int row;
        final String name;
        final Map<String, String> values;

        RowData(int row, String name, Map<String, String> values) {
            this.row = row;
            this.name = name;
            this.values = values;
        }
    }
}
