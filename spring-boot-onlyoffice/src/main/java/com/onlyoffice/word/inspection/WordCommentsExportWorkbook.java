package com.onlyoffice.word.inspection;

import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.workbook.xml.SpreadsheetDefaultStyle;

import org.apache.poi.ss.SpreadsheetVersion;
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
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** 按选件顺序写入文件索引与完整讨论明细。@author WangYunL */
final class WordCommentsExportWorkbook {
    private static final int MAX_MESSAGES = 10000;
    private static final int MAX_CHARACTERS = 2_000_000;
    private static final int WIDTH_UNIT = 256;
    private static final String[] INDEX_COLUMNS = {"序号", "源文件名", "文件 ID", "未解决讨论", "已解决讨论", "导出讨论"};
    private static final String[] DETAIL_COLUMNS = {"文件序号", "源文件名", "批注 ID", "正文段落", "讨论状态", "消息序号", "类型", "作者", "批注正文"};
    private static final int[] INDEX_WIDTHS = {9, 36, 40, 16, 16, 16};
    private static final int[] DETAIL_WIDTHS = {12, 36, 14, 14, 14, 13, 13, 24, 72};
    private final XSSFWorkbook workbook;
    private final Sheet index;
    private final Sheet messages;
    private final CellStyle wrapText;
    private int messageCount;
    private int characters;

    WordCommentsExportWorkbook(XSSFWorkbook workbook) {
        this.workbook = workbook;
        SpreadsheetDefaultStyle.addToNewWorkbook(workbook);
        CellStyle headings = workbook.createCellStyle();
        headings.setFillForegroundColor(IndexedColors.DARK_BLUE.getIndex());
        headings.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        Font font = workbook.createFont();
        font.setBold(true);
        font.setColor(IndexedColors.WHITE.getIndex());
        headings.setFont(font);
        wrapText = workbook.createCellStyle();
        wrapText.setWrapText(true);
        index = sheet("文件汇总", INDEX_COLUMNS, INDEX_WIDTHS, headings);
        messages = sheet("批注明细", DETAIL_COLUMNS, DETAIL_WIDTHS, headings);
    }

    void add(int order, LocalDocumentStore.Document source, List<WordCommentInventory.ThreadEntry> entries,
             WordCommentsBatchExport.Status status) {
        int resolved = 0;
        int included = 0;
        for (WordCommentInventory.ThreadEntry thread : entries) {
            if (thread.resolved) {
                resolved++;
            }
            if (status.includes(thread.resolved)) {
                included++;
                addThread(order, source.getName(), thread);
            }
        }
        Row summary = index.createRow(order);
        summary.createCell(0).setCellValue(order);
        summary.createCell(1).setCellValue(source.getName());
        summary.createCell(2).setCellValue(source.getId());
        summary.createCell(3).setCellValue(entries.size() - resolved);
        summary.createCell(4).setCellValue(resolved);
        summary.createCell(5).setCellValue(included);
    }

    private void addThread(int order, String file, WordCommentInventory.ThreadEntry thread) {
        message(order, file, thread, 0, thread.author, thread.text);
        int number = 0;
        for (WordCommentInventory.Message reply : thread.replies) {
            message(order, file, thread, ++number, reply.author, reply.text);
        }
    }

    private void message(int order, String file, WordCommentInventory.ThreadEntry thread, int number, String author, String text) {
        characters += text.length() + author.length();
        int cellLimit = SpreadsheetVersion.EXCEL2007.getMaxTextLength();
        if (text.length() > cellLimit || author.length() > cellLimit || thread.id.length() > cellLimit) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "有批注内容超过 Excel 单元格长度上限");
        }
        if (messageCount >= MAX_MESSAGES || characters > MAX_CHARACTERS) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "批注明细超过导出容量，请减少文件或筛选状态后重试");
        }
        Row row = messages.createRow(++messageCount);
        row.createCell(0).setCellValue(order);
        row.createCell(1).setCellValue(file);
        row.createCell(2).setCellValue(thread.id);
        if (thread.paragraph > 0) {
            row.createCell(3).setCellValue(thread.paragraph);
        }
        row.createCell(4).setCellValue(thread.resolved ? "已解决" : "未解决");
        row.createCell(5).setCellValue(number);
        row.createCell(6).setCellValue(number == 0 ? "根批注" : "回复");
        row.createCell(7).setCellValue(author);
        row.createCell(8).setCellValue(text);
        row.getCell(8).setCellStyle(wrapText);
    }

    void write(Path target) throws IOException {
        index.setAutoFilter(new CellRangeAddress(0, index.getLastRowNum(), 0, INDEX_COLUMNS.length - 1));
        messages.setAutoFilter(new CellRangeAddress(0, messageCount, 0, DETAIL_COLUMNS.length - 1));
        try (OutputStream output = Files.newOutputStream(target)) {
            workbook.write(output);
        }
    }

    private Sheet sheet(String name, String[] columns, int[] widths, CellStyle headings) {
        Sheet result = workbook.createSheet(name);
        result.createFreezePane(0, 1);
        Row header = result.createRow(0);
        for (int column = 0; column < columns.length; column++) {
            header.createCell(column).setCellValue(columns[column]);
            header.getCell(column).setCellStyle(headings);
            result.setColumnWidth(column, widths[column] * WIDTH_UNIT);
        }
        return result;
    }
}
