package com.onlyoffice.document.template;

import com.onlyoffice.document.csv.CsvExcelImportSource;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** 读取 CSV 逻辑记录作为模板数据，保留前导零和引号内的原始文字。@author WangYunL */
final class TemplateMergeCsv {
    private static final int MAX_BYTES = 2 * 1024 * 1024;

    private TemplateMergeCsv() {
    }

    static TemplateMergeWorkbook.Table read(Path source, String encoding, String separator) throws IOException {
        if (Files.size(source) > MAX_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "CSV 文件最多 2 MiB");
        }
        CsvExcelImportSource data = CsvExcelImportSource.read(Files.readAllBytes(source), encoding, separator);
        List<String> heading = data.rows.get(0);
        if (heading.size() > TemplateMergeWorkbook.MAX_COLUMNS) {
            throw invalid("请在 CSV 首条记录填写列名，最多 48 列");
        }
        List<String> columns = TemplateMergeWorkbook.requireHeaders(new ArrayList<>(heading));
        List<TemplateMergeWorkbook.DataRow> records = new ArrayList<>();
        int characters = 0;
        for (int index = 1; index < data.rows.size(); index++) {
            int number = index + 1;
            List<String> values = record(data.rows.get(index), columns.size(), number);
            if (values.stream().allMatch(String::isEmpty)) {
                continue;
            }
            characters += values.stream().mapToInt(String::length).sum();
            TemplateMergeWorkbook.checkRecordLimit(records.size(), characters);
            records.add(new TemplateMergeWorkbook.DataRow(number, values));
        }
        return new TemplateMergeWorkbook.Table(columns, records);
    }

    private static List<String> record(List<String> original, int columns, int number) {
        List<String> values = new ArrayList<>(columns);
        for (int index = 0; index < columns; index++) {
            String value = index < original.size() ? original.get(index) : "";
            if (value.length() > TemplateMergeRequest.MAX_VALUE) {
                throw invalid("第 " + number + " 条记录、第 " + (index + 1) + " 列内容过长");
            }
            values.add(value);
        }
        for (int index = columns; index < original.size(); index++) {
            if (!original.get(index).trim().isEmpty()) {
                throw invalid("第 " + number + " 条记录包含没有列名的数据");
            }
        }
        return values;
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, message);
    }
}
