package com.onlyoffice.document.csv;

import com.onlyoffice.workbook.xml.SpreadsheetDefaultStyle;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 生成包含默认命名样式的 CSV 工作簿，只有明确选择的列才尝试写入数值。
 * @author WangYunL
 * @since 2026-12-19
 */
public final class CsvExcelImportWriter {
    private static final int MAX_SIGNIFICANT_DIGITS = 15;
    private static final int MAX_DECIMAL_LENGTH = 64;
    private static final Pattern DECIMAL = Pattern.compile("-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?");

    /** 工具类仅提供静态写入方法。@author WangYunL 2026-12-19 */
    private CsvExcelImportWriter() {
    }

    /**
     * 核对指定的数值列是否位于原始 CSV 范围内。
     * @param source 已解析的源数据
     * @param numericColumns 从 1 起算的数值列
     * @throws ResponseStatusException 列号越界时返回 400
     * @author WangYunL
     * @since 2026-12-19
     */
    static void validateColumns(CsvExcelImportSource source, Set<Integer> numericColumns) {
        if (numericColumns.stream().anyMatch(index -> index < 1 || index > source.columns)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "数值列超出 CSV 的列范围");
        }
    }

    /**
     * 按原列顺序生成包含全部字段的工作簿。
     * @param source 选定的完整逻辑记录
     * @param numericColumns 需要识别为数值的列，空集合表示全部按文本写入
     * @param header 是否冻结表头
     * @return XLSX 文件字节
     * @throws IOException 写出工作簿失败
     * @author WangYunL
     * @since 2026-12-19
     */
    static byte[] write(CsvExcelImportSource source, Set<Integer> numericColumns, boolean header) throws IOException {
        return write(source, numericColumns, header, CsvExcelImportColumns.read(null, source.columns));
    }

    /**
     * 按列映射写入 CSV，复用项目的 Normal 样式声明以兼容外部读取工具。
     * @param source 需要写入的逻辑记录
     * @param numericColumns 从 1 起算的源数值列
     * @param header 是否将第一条记录作为表头
     * @param columns 选列与输出位置映射
     * @return XLSX 文件字节
     * @throws IOException 写出工作簿失败
     * @author WangYunL
     * @since 2026-12-19
     */
    public static byte[] write(CsvExcelImportSource source, Set<Integer> numericColumns, boolean header,
                        CsvExcelImportColumns columns) throws IOException {
        return write(source, numericColumns, header, columns, 0);
    }

    /**
     * 选列导出在缺列行的末列保留空文本，确保电子表格应用能识别末尾的空记录。
     * @param source 原始命中记录
     * @param numericColumns 需要按数值写出的列
     * @param header 是否冻结表头
     * @param columns 输出列映射
     * @param outputWidth 显式选择的列数，零表示保留既有稀疏写入规则
     * @return 生成的工作簿
     * @throws IOException 生成附件失败
     * @author WangYunL
     * @since 2026-12-20
     */
    public static byte[] write(CsvExcelImportSource source, Set<Integer> numericColumns, boolean header,
                        CsvExcelImportColumns columns, int outputWidth) throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            SpreadsheetDefaultStyle.addToNewWorkbook(workbook);
            Sheet sheet = workbook.createSheet("数据");
            CellStyle textStyle = workbook.createCellStyle();
            textStyle.setDataFormat(workbook.createDataFormat().getFormat("@"));
            if (header) {
                sheet.createFreezePane(0, 1);
            }
            for (int index = 0; index < source.rows.size(); index++) {
                Row row = sheet.createRow(index);
                writeRow(row, source.rows.get(index), numericColumns, textStyle, header && index == 0, columns);
                if (outputWidth > 0 && row.getLastCellNum() < outputWidth) {
                    Cell empty = row.createCell(outputWidth - 1);
                    empty.setCellStyle(textStyle);
                    empty.setCellValue("");
                }
            }
            workbook.write(output);
            return output.toByteArray();
        }
    }

    /**
     * 将一条逻辑记录写入目标行，未选列跳过。
     * @param row 接收内容的目标行
     * @param source 原始字段
     * @param numericColumns 从 1 起算的源数值列
     * @param textStyle 文本格式
     * @param header 当前行是否为表头
     * @param columns 列位置映射
     * @author WangYunL
     * @since 2026-12-19
     */
    private static void writeRow(Row row, List<String> source, Set<Integer> numericColumns, CellStyle textStyle, boolean header,
                                 CsvExcelImportColumns columns) {
        for (int index = 0; index < source.size(); index++) {
            int target = columns.target(index);
            if (target < 0) {
                continue;
            }
            Cell cell = row.createCell(target);
            String value = source.get(index);
            Double number = !header && numericColumns.contains(index + 1) ? safeNumber(value) : null;
            if (number == null) {
                cell.setCellStyle(textStyle);
                cell.setCellValue(value);
            } else {
                cell.setCellValue(number);
            }
        }
    }

    /**
     * 检查十进制数能否在表格中按数值精确保存。
     * @param value 原始字段文本
     * @return 通过精度校验的数值，需保留文本时返回 null
     * @author WangYunL
     * @since 2026-12-19
     */
    private static Double safeNumber(String value) {
        if (value.length() > MAX_DECIMAL_LENGTH || !DECIMAL.matcher(value).matches()) {
            return null;
        }
        BigDecimal number = new BigDecimal(value).stripTrailingZeros();
        double result = number.doubleValue();
        boolean exact = Double.isFinite(result) && BigDecimal.valueOf(result).compareTo(number) == 0;
        return exact && number.precision() <= MAX_SIGNIFICANT_DIGITS ? result : null;
    }
}
