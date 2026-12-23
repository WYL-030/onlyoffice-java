package com.onlyoffice.workbook.inspection;

import com.onlyoffice.workbook.comparison.WorkbookComparison;
import com.onlyoffice.workbook.comparison.WorkbookSheetLayout;

import org.apache.poi.ss.SpreadsheetVersion;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.IntPredicate;
import java.util.regex.Pattern;

/** 导出工作表保存的显示值，尊重原有格式和行列可见性。@author WangYunL */
final class WorkbookSheetCsv {
    private static final int MAX_CELLS = 250000;
    private static final int MAX_BYTES = 16 * 1024 * 1024;
    private static final Pattern ADDRESS = Pattern.compile("[A-Za-z]{1,3}[1-9][0-9]{0,6}(?::[A-Za-z]{1,3}[1-9][0-9]{0,6})?");
    private static final Pattern FORMULA_PREFIX = Pattern.compile("^[\\s\\p{Z}\\p{Cc}\\uFEFF]*[=+\\-@]");
    private static final Pattern DECIMAL = Pattern.compile("[+-]?[0-9]+(?:\\.[0-9]+)?(?:[Ee][+-]?[0-9]+)?%?");
    private static final Pattern FILENAME_SPECIAL = Pattern.compile("[\\p{Cntrl}<>:\"/\\\\|?*]");

    private WorkbookSheetCsv() {
    }

    static Export export(XSSFWorkbook book, int index, String input, boolean includeHidden, char delimiter) {
        WorkbookComparison.checkWorkbook(book);
        return exportVerifiedSheet(book, index, input, includeHidden, delimiter);
    }

    /** 批量导出先校验工作簿一次，各页签复用完全相同的 CSV 规则。@author WangYunL */
    static Export exportVerifiedSheet(XSSFWorkbook book, int index, String input, boolean includeHidden, char delimiter) {
        if (index < 0 || index >= book.getNumberOfSheets()) {
            throw invalid("请选择有效的工作表");
        }
        XSSFSheet sheet = book.getSheetAt(index);
        CellRangeAddress bounds = bounds(sheet, input);
        IntPredicate rows = includeHidden ? position -> true : WorkbookSheetLayout.rowVisibility(sheet);
        IntPredicate columns = includeHidden ? position -> true : WorkbookSheetLayout.columnVisibility(sheet);
        List<Integer> includedColumns = new ArrayList<>();
        for (int indexColumn = bounds.getFirstColumn(); indexColumn <= bounds.getLastColumn(); indexColumn++) {
            if (columns.test(indexColumn)) {
                includedColumns.add(indexColumn);
            }
        }
        byte[] bytes = write(sheet, bounds, rows, includedColumns, delimiter);
        return new Export(FILENAME_SPECIAL.matcher(sheet.getSheetName()).replaceAll("_") + ".csv", bytes);
    }

    private static CellRangeAddress bounds(XSSFSheet sheet, String input) {
        String trimmed = input.trim();
        String address = trimmed.isEmpty() ? WorkbookStructureInspection.dataRange(sheet) : trimmed;
        if (!ADDRESS.matcher(address).matches()) {
            throw invalid("请输入 A1 或 A1:D50 形式的有效单元格范围");
        }
        CellRangeAddress range;
        try {
            range = CellRangeAddress.valueOf(address.toUpperCase(Locale.ROOT));
            range.validate(SpreadsheetVersion.EXCEL2007);
        } catch (IllegalArgumentException failure) {
            throw invalid("单元格范围超出工作表边界");
        }
        long rows = range.getLastRow() - range.getFirstRow() + 1L;
        long columns = range.getLastColumn() - range.getFirstColumn() + 1L;
        if (rows * columns > MAX_CELLS) {
            throw tooLarge();
        }
        return range;
    }

    /** 分隔符只用于列边界，保留 UTF-8、字段引号和既有值处理。@author WangYunL */
    private static byte[] write(XSSFSheet sheet, CellRangeAddress bounds, IntPredicate visible, List<Integer> columns, char delimiter) {
        if (columns.isEmpty()) {
            throw invalid("所选范围内没有可导出的列");
        }
        DataFormatter formatter = new DataFormatter(Locale.SIMPLIFIED_CHINESE);
        formatter.setUseCachedValuesForFormulaCells(true);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        append(output, "\uFEFF");
        boolean written = false;
        for (int index = bounds.getFirstRow(); index <= bounds.getLastRow(); index++) {
            if (visible.test(index)) {
                writeRow(output, sheet.getRow(index), columns, formatter, delimiter);
                written = true;
            }
        }
        if (!written) {
            throw invalid("所选范围内没有可导出的行");
        }
        return output.toByteArray();
    }

    private static void writeRow(ByteArrayOutputStream output, Row row, List<Integer> columns, DataFormatter formatter, char delimiter) {
        boolean first = true;
        for (int column : columns) {
            if (!first) {
                output.write(delimiter);
            }
            XSSFCell cell = row == null ? null : (XSSFCell) row.getCell(column);
            append(output, "\"" + value(cell, formatter).replace("\"", "\"\"") + "\"");
            first = false;
        }
        append(output, "\r\n");
    }

    private static String value(XSSFCell cell, DataFormatter formatter) {
        if (cell == null) {
            return "";
        }
        boolean formula = cell.getCellType() == CellType.FORMULA;
        String raw = cell.getRawValue();
        boolean hasSavedValue = raw != null && !raw.isEmpty();
        if (formula && !hasSavedValue) {
            return "";
        }
        CellType type = formula ? cell.getCachedFormulaResultType() : cell.getCellType();
        String text = type == CellType.ERROR ? raw : formatter.formatCellValue(cell);
        if (text == null) {
            return "";
        }
        // 保留真正的负数。以公式字符开头的文本按文本导出，避免打开 CSV 时执行。@author WangYunL
        boolean safeNumber = type == CellType.NUMERIC && DECIMAL.matcher(text).matches();
        return !safeNumber && FORMULA_PREFIX.matcher(text).find() ? "'" + text : text;
    }

    private static void append(ByteArrayOutputStream output, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_BYTES - output.size()) {
            throw tooLarge();
        }
        output.write(bytes, 0, bytes.length);
    }

    private static ResponseStatusException invalid(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }

    private static ResponseStatusException tooLarge() {
        return new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "CSV 超过单次导出上限，请缩小单元格范围");
    }

    /** 文件名与 CSV 同时从已校验的工作簿快照取得。@author WangYunL */
    static final class Export {
        final String filename;
        final byte[] bytes;

        Export(String filename, byte[] bytes) {
            this.filename = filename;
            this.bytes = bytes;
        }
    }
}
