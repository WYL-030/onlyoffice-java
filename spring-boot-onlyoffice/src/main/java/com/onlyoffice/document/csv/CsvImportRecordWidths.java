package com.onlyoffice.document.csv;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.onlyoffice.document.storage.DocumentDigest;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;

/** 用选中范围的首条逻辑记录作为列数基准，按源记录号报告缺列和多列。@author WangYunL */
final class CsvImportRecordWidths {
    private static final int SAMPLE_LIMIT = 12;
    public final int expectedColumns;
    public final int fewerRows;
    public final int extraRows;
    public final List<Sample> sample;

    private CsvImportRecordWidths(CsvExcelImportSource source, int firstRow) {
        expectedColumns = source.rows.get(0).size();
        int fewer = 0;
        int extra = 0;
        sample = new ArrayList<>(SAMPLE_LIMIT);
        for (int index = 1; index < source.rows.size(); index++) {
            int width = source.rows.get(index).size();
            if (width == expectedColumns) {
                continue;
            }
            if (width < expectedColumns) {
                fewer++;
            } else {
                extra++;
            }
            if (sample.size() < SAMPLE_LIMIT) {
                sample.add(new Sample(firstRow + index, width));
            }
        }
        fewerRows = fewer;
        extraRows = extra;
    }

    static Preview preview(CsvExcelImportSource source, int firstRow) {
        return new Preview(source.preview(), new CsvImportRecordWidths(source, firstRow), fingerprint(source.rows.get(0)));
    }

    /** 对完整逻辑表头按单元格加长度边界，避免使用截断预览或拼接分隔符产生等价输入。@author WangYunL */
    private static String fingerprint(List<String> header) {
        StringBuilder values = new StringBuilder().append(header.size()).append(':');
        for (String cell : header) {
            values.append(cell.length()).append(':').append(cell);
        }
        return DocumentDigest.sha256(values.toString());
    }

    /** 严格创建重跑服务端检查，不以浏览器的预览结果作为依据。@author WangYunL */
    static void requireConsistent(CsvExcelImportSource source, int firstRow) {
        CsvImportRecordWidths widths = new CsvImportRecordWidths(source, firstRow);
        if (!widths.sample.isEmpty()) {
            Sample first = widths.sample.get(0);
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "第 " + first.record + " 条记录有 " + first.columns + " 列，首条导入记录有 " + widths.expectedColumns + " 列");
        }
    }

    /** 只返回源记录号和真实列数，避免将额外的单元格内容回传。@author WangYunL */
    static final class Sample {
        public final int record;
        public final int columns;

        private Sample(int record, int columns) {
            this.record = record;
            this.columns = columns;
        }
    }

    /** 保留预览原有字段，同时增加完整范围的列数检查结果。@author WangYunL */
    static final class Preview {
        @JsonUnwrapped
        public final CsvExcelImportSource.Preview preview;
        public final CsvImportRecordWidths recordWidths;
        public final String headerFingerprint;

        private Preview(CsvExcelImportSource.Preview preview, CsvImportRecordWidths recordWidths, String headerFingerprint) {
            this.preview = preview;
            this.recordWidths = recordWidths;
            this.headerFingerprint = headerFingerprint;
        }
    }
}
