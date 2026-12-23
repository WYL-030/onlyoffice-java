package com.onlyoffice.editor.form;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.onlyoffice.workbook.xml.SpreadsheetDefaultStyle;

import org.apache.poi.ss.SpreadsheetVersion;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 每个来源表单使用独立页签，同一源的提交记录按字段键对齐。@author WangYunL */
final class PdfFormFieldWorkbook {
    private static final int MAX_FIELDS = 512;
    private static final int MAX_SIGNIFICANT_DIGITS = 15;
    private static final int COLUMN_WIDTH = 28 * 256;
    private static final int FIELD_START = 3;
    private static final List<String> RECORD_HEADERS = Arrays.asList("提交编号", "提交文件名", "提交时间（UTC）");
    private static final List<String> INDEX_HEADERS = Arrays.asList("工作表", "源表单", "来源 ID", "提交数");

    private PdfFormFieldWorkbook() {
    }

    static void write(List<Map<String, Object>> records, Path target) throws IOException {
        Map<String, Group> sources = new LinkedHashMap<>();
        for (Map<String, Object> record : records) {
            String id = record.get("sourceId").toString();
            Group group = sources.computeIfAbsent(id, key -> new Group(key, record.get("name").toString()));
            group.add(record);
        }
        try (XSSFWorkbook workbook = new XSSFWorkbook(); OutputStream stream = Files.newOutputStream(target)) {
            CellStyle header = headerStyle(workbook);
            Sheet index = workbook.createSheet("表单索引");
            writeHeader(index, INDEX_HEADERS, header);
            index.createFreezePane(0, 1);
            int tab = 0;
            for (Group group : sources.values()) {
                String name = "表单 " + ++tab;
                writeGroup(workbook.createSheet(name), group, header);
                Row summary = index.createRow(tab);
                text(summary.createCell(0), name);
                text(summary.createCell(1), group.name);
                text(summary.createCell(2), group.id);
                summary.createCell(FIELD_START).setCellValue(group.rows.size());
            }
            SpreadsheetDefaultStyle.addToNewWorkbook(workbook);
            workbook.write(stream);
        }
    }

    private static void writeGroup(Sheet sheet, Group group, CellStyle header) {
        List<String> headings = new ArrayList<>(RECORD_HEADERS);
        headings.addAll(group.columns.keySet());
        writeHeader(sheet, headings, header);
        sheet.createFreezePane(FIELD_START, 1);
        for (Submission submission : group.rows) {
            Row row = sheet.createRow(sheet.getLastRowNum() + 1);
            text(row.createCell(0), submission.id);
            text(row.createCell(1), submission.name);
            text(row.createCell(2), submission.time);
            submission.values.forEach((key, values) -> writeValues(row.createCell(group.columns.get(key)), values));
        }
        sheet.setAutoFilter(new CellRangeAddress(0, sheet.getLastRowNum(), 0, headings.size() - 1));
    }

    private static void writeHeader(Sheet sheet, List<String> headings, CellStyle style) {
        Row row = sheet.createRow(0);
        for (int column = 0; column < headings.size(); column++) {
            Cell cell = row.createCell(column);
            text(cell, headings.get(column));
            cell.setCellStyle(style);
            sheet.setColumnWidth(column, COLUMN_WIDTH);
        }
    }

    private static CellStyle headerStyle(XSSFWorkbook workbook) {
        CellStyle style = workbook.createCellStyle();
        Font font = workbook.createFont();
        font.setBold(true);
        font.setColor(IndexedColors.WHITE.getIndex());
        style.setFont(font);
        style.setFillForegroundColor(IndexedColors.DARK_BLUE.getIndex());
        style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        return style;
    }

    /** 多值作为 JSON 文本保留；普通文本原样写入，避免前导零或公式样式字符串变形。@author WangYunL */
    private static void writeValues(Cell cell, List<JsonNode> values) {
        if (values.size() > 1) {
            ArrayNode repeated = JsonNodeFactory.instance.arrayNode().addAll(values);
            text(cell, repeated.toString());
            return;
        }
        JsonNode item = values.get(0);
        if (item.isBoolean()) {
            cell.setCellValue(item.booleanValue());
        } else if (item.isNumber() && canUseNumber(item)) {
            cell.setCellValue(item.doubleValue());
        } else if (!item.isNull() && !item.isMissingNode()) {
            text(cell, item.isTextual() ? item.textValue() : item.toString());
        }
    }

    private static boolean canUseNumber(JsonNode item) {
        double number = item.doubleValue();
        if (!Double.isFinite(number)) {
            return false;
        }
        BigDecimal decimal = item.decimalValue().stripTrailingZeros();
        return decimal.precision() <= MAX_SIGNIFICANT_DIGITS && BigDecimal.valueOf(number).compareTo(decimal) == 0;
    }

    private static void text(Cell cell, String value) {
        if (value.length() > SpreadsheetVersion.EXCEL2007.getMaxTextLength()) {
            throw invalid("有字段超过 Excel 单元格长度上限，请使用 JSON 下载完整值");
        }
        cell.setCellValue(value);
    }

    private static ResponseStatusException invalid(String reason) {
        return new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, reason);
    }

    /** 以源表单 ID 分组，按所选记录和字段首次出现的次序建立列。@author WangYunL */
    private static final class Group {
        private final String id;
        private final String name;
        private final Map<String, Integer> columns = new LinkedHashMap<>();
        private final List<Submission> rows = new ArrayList<>();

        private Group(String id, String name) {
            this.id = id;
            this.name = name;
        }

        private void add(Map<String, Object> record) {
            Submission submission = new Submission(record);
            for (String key : submission.values.keySet()) {
                columns.computeIfAbsent(key, ignored -> columns.size() + FIELD_START);
            }
            if (columns.size() > MAX_FIELDS) {
                throw invalid("同一来源的表单最多汇总 512 个字段，请缩小选择范围");
            }
            rows.add(submission);
        }
    }

    /** 单条记录保留自己的文件名与字段值，结构不同的记录留空缺失列。@author WangYunL */
    private static final class Submission {
        private final String id;
        private final String name;
        private final String time;
        private final Map<String, List<JsonNode>> values = new LinkedHashMap<>();

        private Submission(Map<String, Object> record) {
            id = record.get("id").toString();
            name = record.get("name").toString();
            time = record.get("submittedAt").toString();
            JsonNode fields = (JsonNode) record.get("fields");
            if (fields == null || !fields.isArray()) {
                throw invalid("当前记录的字段格式不支持 Excel 汇总，请使用 JSON 下载");
            }
            for (JsonNode field : fields) {
                JsonNode key = field.path("key");
                if (!key.isTextual() || key.textValue().trim().isEmpty()) {
                    throw invalid("有字段缺少可用的字段名，请使用 JSON 下载");
                }
                values.computeIfAbsent(key.textValue(), ignored -> new ArrayList<>()).add(field.path("value"));
            }
        }
    }
}
