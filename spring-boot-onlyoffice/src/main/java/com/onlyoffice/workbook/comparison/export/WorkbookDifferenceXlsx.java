package com.onlyoffice.workbook.comparison.export;

import com.onlyoffice.workbook.comparison.WorkbookComparisonResult;
import com.onlyoffice.workbook.comparison.WorkbookMarkManifest;
import com.onlyoffice.workbook.xml.SpreadsheetDefaultStyle;

import org.apache.poi.ss.SpreadsheetVersion;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** 将已校验的差异导出为可筛选的工作簿，公式和原始值均按文本保存。@author WangYunL */
public final class WorkbookDifferenceXlsx {
    public static final String MEDIA_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final int TYPE_COLUMN = 8;
    private static final int ORIGINAL_START = 9;
    private static final int REVISED_START = 14;
    private static final int EXCEL_PRECISION = 15;
    private static final int[] WIDTHS = {28, 28, 22, 22, 18, 22, 18, 18, 24, 14, 28, 28, 32, 20, 14, 28, 28, 32, 20, 23, 25};

    private WorkbookDifferenceXlsx() {
    }

    public static void write(Path output, WorkbookComparisonResult result, List<WorkbookComparisonResult.Change> changes,
                      WorkbookDifferenceExportScope scope)
        throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            CellStyle header = style(workbook, IndexedColors.BLUE_GREY, true);
            CellStyle neutral = style(workbook, null, false);
            CellStyle original = style(workbook, IndexedColors.ROSE, false);
            CellStyle revised = style(workbook, IndexedColors.LIGHT_GREEN, false);
            CellStyle percent = style(workbook, null, false);
            percent.setDataFormat(workbook.createDataFormat().getFormat("0.######%"));
            Sheet details = workbook.createSheet("差异明细");
            String[] source = WorkbookMarkManifest.header();
            String[] headers = Arrays.copyOf(source, source.length + 2);
            headers[source.length] = "差额（新版减原表）";
            headers[source.length + 1] = "变动率（基于原值绝对值）";
            textRow(details.createRow(0), headers, header);
            Map<String, Integer> counts = new TreeMap<>();
            for (int i = 0; i < changes.size(); i++) {
                WorkbookComparisonResult.Change change = changes.get(i);
                String[] values = WorkbookMarkManifest.fields(result, change);
                Row row = details.createRow(i + 1);
                for (int column = 0; column < values.length; column++) {
                    CellStyle cellStyle = column < ORIGINAL_START ? neutral : column < REVISED_START ? original : revised;
                    text(row, column, values[column], cellStyle);
                }
                writeMetrics(row, values.length, WorkbookDifferenceMetrics.from(change), neutral, percent);
                counts.merge(values[TYPE_COLUMN], 1, Integer::sum);
            }
            for (int i = 0; i < WIDTHS.length; i++) {
                details.setColumnWidth(i, WIDTHS[i] * 256);
            }
            details.createFreezePane(0, 1);
            details.setAutoFilter(new CellRangeAddress(0, changes.size(), 0, headers.length - 1));
            WorkbookDifferenceIndex.write(workbook.createSheet("工作表索引"), details, result, changes, header, neutral);
            writeSummary(workbook.createSheet("导出概况"), result, changes.size(), counts, header, neutral, scope);
            Set<String> fields = result.recordSummary == null ? null : result.recordSummary.compareFields;
            if (fields != null && !fields.isEmpty()) {
                WorkbookDifferenceFieldIndex.write(workbook.createSheet("比较字段"), fields, result.changes, changes, header, neutral);
            }
            SpreadsheetDefaultStyle.addToNewWorkbook(workbook);
            try (OutputStream stream = Files.newOutputStream(output)) {
                workbook.write(stream);
            }
        }
    }

    /** 写入可直接排序的数值，超过 Excel 数值精度时保留十进制文本。@author WangYunL */
    private static void writeMetrics(Row row, int firstColumn, WorkbookDifferenceMetrics metrics,
                                     CellStyle ordinary, CellStyle percent) {
        if (metrics == null) {
            return;
        }
        decimal(row, firstColumn, metrics.delta, ordinary, "");
        if (metrics.rate == null) {
            return;
        }
        if (metrics.rate.signum() == 0) {
            text(row, firstColumn + 1, metrics.delta.signum() < 0 ? "-<0.000001%" : "+<0.000001%", ordinary);
        } else {
            decimal(row, firstColumn + 1, metrics.rate, percent, "%");
        }
    }

    private static void decimal(Row row, int column, BigDecimal value, CellStyle style, String suffix) {
        BigDecimal normalized = value.stripTrailingZeros();
        double numeric = normalized.doubleValue();
        if (normalized.precision() <= EXCEL_PRECISION && Double.isFinite(numeric) && Math.abs(numeric) >= Double.MIN_NORMAL
            && BigDecimal.valueOf(numeric).compareTo(normalized) == 0) {
            Cell cell = row.createCell(column);
            cell.setCellValue(numeric);
            cell.setCellStyle(style);
        } else {
            BigDecimal display = suffix.isEmpty() ? normalized : normalized.movePointRight(2);
            text(row, column, display.toPlainString() + suffix, style);
        }
    }

    private static void writeSummary(Sheet sheet, WorkbookComparisonResult result, int totalExported,
                                     Map<String, Integer> counts, CellStyle header, CellStyle ordinary, WorkbookDifferenceExportScope scope) {
        sheet.setColumnWidth(0, 26 * 256);
        sheet.setColumnWidth(1, 56 * 256);
        textRow(sheet.createRow(0), new String[] {"项目", "说明"}, header);
        textRow(sheet.createRow(1), new String[] {"原表文件", result.originalName}, ordinary);
        textRow(sheet.createRow(2), new String[] {"新版文件", result.revisedName}, ordinary);
        String rule = result.recordSummary != null ? "按编号匹配" : "按地址比较";
        if (result.recordSummary != null && result.recordSummary.ignoreKeyCase) {
            rule += " · 编号忽略英文字母大小写";
        }
        if (result.recordSummary != null && result.recordSummary.matchNumericText) {
            rule += " · 文本与数值编号按值匹配";
        }
        if (result.recordSummary != null && result.recordSummary.compareFields != null && !result.recordSummary.compareFields.isEmpty()) {
            rule += " · 指定 " + result.recordSummary.compareFields.size() + " 个字段";
        }
        textRow(sheet.createRow(3), new String[] {"比较方式", rule}, ordinary);
        if (result.selectedSheetsOnly) {
            textRow(sheet.createRow(4), new String[] {"比较范围", "仅比较指定工作表"}, ordinary);
        }
        countRow(sheet.createRow(5), "导出条数", totalExported, ordinary);
        countRow(sheet.createRow(6), "比较差异总数", result.changes.size(), ordinary);
        textRow(sheet.createRow(8), new String[] {"差异类型", "导出条数"}, header);
        int index = 9;
        for (Map.Entry<String, Integer> entry : counts.entrySet()) {
            countRow(sheet.createRow(index++), entry.getKey(), entry.getValue(), ordinary);
        }
        textRow(sheet.createRow(index + 1), new String[] {"数值指标",
            "变动率 = 差额 ÷ 原值绝对值。原值为零时变动率留空。超出可保存精度的指标按文本保留。"}, ordinary);
        writeScope(sheet, index + 3, header, ordinary, scope);
    }

    /** 将前端筛选说明写成纯文本，与服务端重建的比较统计分区展示。@author WangYunL */
    private static void writeScope(Sheet sheet, int index, CellStyle header, CellStyle ordinary, WorkbookDifferenceExportScope scope) {
        textRow(sheet.createRow(index++), new String[] {"导出条件", "说明"}, header);
        textRow(sheet.createRow(index++), new String[] {"导出方式", scope.label}, ordinary);
        String time = OffsetDateTime.now(ZoneOffset.ofHours(8)).truncatedTo(ChronoUnit.SECONDS).toString();
        textRow(sheet.createRow(index++), new String[] {"生成时间（北京时间）", time}, ordinary);
        for (Map.Entry<String, String> filter : scope.filters.entrySet()) {
            textRow(sheet.createRow(index++), new String[] {filter.getKey(), filter.getValue()}, ordinary);
        }
    }

    private static void countRow(Row row, String label, int count, CellStyle style) {
        text(row, 0, label, style);
        Cell cell = row.createCell(1);
        cell.setCellValue(count);
        cell.setCellStyle(style);
    }

    private static void textRow(Row row, String[] values, CellStyle style) {
        for (int i = 0; i < values.length; i++) {
            text(row, i, values[i], style);
        }
    }

    private static void text(Row row, int column, String value, CellStyle style) {
        Cell cell = row.createCell(column);
        if (value != null) {
            if (value.length() > SpreadsheetVersion.EXCEL2007.getMaxTextLength()) {
                throw WorkbookComparisonResult.tooLarge("差异文本超过 XLSX 单格长度限制，可使用 CSV 导出");
            }
            cell.setCellValue(value);
        }
        cell.setCellStyle(style);
    }

    private static CellStyle style(XSSFWorkbook book, IndexedColors fill, boolean heading) {
        CellStyle style = book.createCellStyle();
        style.setVerticalAlignment(VerticalAlignment.TOP);
        style.setWrapText(true);
        if (fill != null) {
            style.setFillForegroundColor(fill.getIndex());
            style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        }
        if (heading) {
            Font font = book.createFont();
            font.setBold(true);
            font.setColor(IndexedColors.WHITE.getIndex());
            style.setFont(font);
        }
        return style;
    }
}
