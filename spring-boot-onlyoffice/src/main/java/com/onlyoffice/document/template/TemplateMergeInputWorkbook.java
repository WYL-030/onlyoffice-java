package com.onlyoffice.document.template;

import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** 生成能够直接用于模板批量生成的空白 XLSX。@author WangYunL */
final class TemplateMergeInputWorkbook {
    private static final String DATA_SHEET = "填充数据";
    private static final int COLUMN_WIDTH = 24 * 256;

    private TemplateMergeInputWorkbook() {
    }

    static void write(List<String> fields, Path destination) throws IOException {
        if (fields.isEmpty() || fields.size() > TemplateMergeWorkbook.MAX_COLUMNS) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "生成填写表需要 1 至 " + TemplateMergeWorkbook.MAX_COLUMNS + " 个模板字段");
        }
        List<String> headers = TemplateMergeWorkbook.requireHeaders(new ArrayList<>(fields));
        try (XSSFWorkbook workbook = new XSSFWorkbook(); OutputStream output = Files.newOutputStream(destination)) {
            Sheet sheet = workbook.createSheet(DATA_SHEET);
            Row heading = sheet.createRow(0);
            CellStyle text = workbook.createCellStyle();
            text.setDataFormat(workbook.createDataFormat().getFormat("@"));
            for (int index = 0; index < headers.size(); index++) {
                // 表头写入字符串，整列默认文本格式，方便录入带前导零的编号。@author WangYunL
                heading.createCell(index).setCellValue(headers.get(index));
                sheet.setDefaultColumnStyle(index, text);
                sheet.setColumnWidth(index, COLUMN_WIDTH);
            }
            sheet.createFreezePane(0, 1);
            workbook.write(output);
        }
    }
}
