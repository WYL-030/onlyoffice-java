package com.onlyoffice.word.inspection;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.word.comparison.ComparisonNavigation;
import com.onlyoffice.word.comparison.WordTextStatisticsComparison;
import com.onlyoffice.workbook.xml.SpreadsheetDefaultStyle;

import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.ToIntFunction;

/** 按数字单元格写出章节篇幅、带符号的增减量和可筛选表头。@author WangYunL */
public final class WordChapterStatisticsWorkbook {
    private static final int COLUMN_UNIT = 256;

    private WordChapterStatisticsWorkbook() {
    }

    /** 完成选章校验和完整工作簿写入后，由调用方返回附件。@author WangYunL */
    public static void write(Path target, WordTextStatisticsComparison statistics, ComparisonNavigation manifest,
                             JsonNode request, String originalName, String revisedName) throws IOException {
        JsonNode nested = request.path("includeSubsections");
        if (!nested.isMissingNode() && !nested.isBoolean()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "子章节选项无效");
        }
        JsonNode selection = request.path("chapterRows");
        List<WordChapterStatisticsRows.Entry> entries = WordChapterStatisticsRows.select(statistics, manifest, selection);
        SXSSFWorkbook workbook = new SXSSFWorkbook(100);
        try (SXSSFWorkbook book = workbook; OutputStream output = Files.newOutputStream(target)) {
            book.setCompressTempFiles(true);
            CellStyle style = headerStyle(book);
            summary(book, style, originalName, revisedName, nested.asBoolean(), selection.isMissingNode(), entries.size());
            details(book, style, entries, nested.asBoolean());
            book.setActiveSheet(1);
            book.setSelectedTab(1);
            SpreadsheetDefaultStyle.addToNewWorkbook(book.getXSSFWorkbook());
            book.write(output);
        } finally {
            workbook.dispose();
        }
    }

    private static CellStyle headerStyle(SXSSFWorkbook book) {
        Font font = book.createFont();
        font.setBold(true);
        CellStyle style = book.createCellStyle();
        style.setFont(font);
        style.setFillForegroundColor(IndexedColors.PALE_BLUE.getIndex());
        style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        return style;
    }

    private static void summary(SXSSFWorkbook book, CellStyle style, String original, String revised,
                                boolean nested, boolean whole, int count) {
        Sheet sheet = book.createSheet("统计说明");
        header(sheet, style, Arrays.asList("项目", "范围与数值"));
        sheet.setColumnWidth(0, 22 * COLUMN_UNIT);
        sheet.setColumnWidth(1, 76 * COLUMN_UNIT);
        description(sheet, 1, "原稿", original);
        description(sheet, 2, "新版", revised);
        description(sheet, 3, "导出范围", whole ? "全部章节" : "当前筛选章节");
        description(sheet, 4, "统计口径", nested ? "含子章节" : "直属章节");
        sheet.createRow(5).createCell(0).setCellValue("本次导出章节数");
        sheet.getRow(5).createCell(1).setCellValue(count);
        description(sheet, 6, "增减量", "新版减原稿。缺少对应章节时该侧留空，计算增减时按零处理。");
        if (nested) {
            description(sheet, 7, "汇总提示", "父章节包含子章节，所有行的统计值可能重叠。");
        }
    }

    private static void description(Sheet sheet, int index, String label, String value) {
        Row row = sheet.createRow(index);
        row.createCell(0).setCellValue(label);
        row.createCell(1).setCellValue(value);
    }

    private static void details(SXSSFWorkbook book, CellStyle style, List<WordChapterStatisticsRows.Entry> entries, boolean nested) {
        Sheet sheet = book.createSheet("章节对照");
        List<String> columns = new ArrayList<>(Arrays.asList("配对状态", "原稿序号", "原稿层级", "原稿标题", "新版序号", "新版层级", "新版标题"));
        for (Metric metric : Metric.values()) {
            columns.add("原稿" + metric.label);
            columns.add("新版" + metric.label);
            columns.add(metric.label + "增减");
        }
        header(sheet, style, columns);
        for (int col = 0; col < columns.size(); col++) {
            sheet.setColumnWidth(col, (col == 3 || col == 6 ? 36 : 22) * COLUMN_UNIT);
        }
        sheet.createFreezePane(1, 1);
        for (int index = 0; index < entries.size(); index++) {
            writeChapter(sheet.createRow(index + 1), entries.get(index), nested);
        }
        sheet.setAutoFilter(new CellRangeAddress(0, entries.size(), 0, columns.size() - 1));
    }

    private static void header(Sheet sheet, CellStyle style, List<String> values) {
        Row row = sheet.createRow(0);
        for (int col = 0; col < values.size(); col++) {
            row.createCell(col).setCellValue(values.get(col));
            row.getCell(col).setCellStyle(style);
        }
    }

    private static void writeChapter(Row row, WordChapterStatisticsRows.Entry entry, boolean nested) {
        String alignment = entry.original == null ? "仅新版" : (entry.revised == null ? "仅原稿" : "已配对");
        row.createCell(0).setCellValue(alignment);
        writeIdentity(row, 1, entry.original);
        writeIdentity(row, 4, entry.revised);
        int col = 7;
        for (Metric metric : Metric.values()) {
            int before = metric.read(entry.original, nested);
            int after = metric.read(entry.revised, nested);
            if (entry.original != null) {
                row.createCell(col).setCellValue(before);
            }
            if (entry.revised != null) {
                row.createCell(col + 1).setCellValue(after);
            }
            row.createCell(col + 2).setCellValue(after - before);
            col += 3;
        }
    }

    private static void writeIdentity(Row row, int col, WordTextStatisticsComparison.Chapter chapter) {
        if (chapter != null) {
            row.createCell(col).setCellValue(chapter.number);
            row.createCell(col + 1).setCellValue(chapter.level);
            row.createCell(col + 2).setCellValue(chapter.title);
        }
    }

    /** 统计字段顺序对应页面展示的五项指标。@author WangYunL */
    private enum Metric {
        /** 有至少一个非空白字符的段落数。 */
        PARAGRAPHS("有内容的段落", counts -> counts.textParagraphs),
        /** 正文投影中的全部字符数。 */
        CHARACTERS("字符数（含空白）", counts -> counts.characters),
        /** 减去空白后的正文字符数。 */
        NON_WHITESPACE("字符数（除空白）", counts -> counts.nonWhitespace),
        /** 正文中的汉字数。 */
        HAN("汉字", counts -> counts.hanCharacters),
        /** 非汉字的连续字母数字词组数。 */
        OTHER_WORDS("其他字母数字词组", counts -> counts.otherWords);

        private final String label;
        private final ToIntFunction<WordTextStatistics.Counts> accessor;

        Metric(String label, ToIntFunction<WordTextStatistics.Counts> accessor) {
            this.label = label;
            this.accessor = accessor;
        }

        private int read(WordTextStatisticsComparison.Chapter chapter, boolean nested) {
            return chapter == null ? 0 : accessor.applyAsInt(nested ? chapter.withSubsections : chapter.direct);
        }
    }
}
