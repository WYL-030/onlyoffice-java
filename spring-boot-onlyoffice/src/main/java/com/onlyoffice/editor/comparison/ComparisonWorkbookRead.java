package com.onlyoffice.editor.comparison;

import com.onlyoffice.workbook.xml.WorkbookArchiveBudget;

import org.apache.poi.ooxml.POIXMLException;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.NumberToTextConverter;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Semaphore;
import java.util.regex.Pattern;

/** 从 Excel 读取离线结论、意见和绑定标识，不计算任何公式。@author WangYunL */
@Component
final class ComparisonWorkbookRead {
    private static final int MAX_FILE = 16 * WorkbookArchiveBudget.MIB;
    private static final int MAX_EXPANDED = 64;
    private static final int MAX_COLUMNS = 30;
    private static final String XLSX_SUFFIX = ".xlsx";
    private static final Pattern ORDINAL = Pattern.compile("[1-9][0-9]{0,4}");
    private final Semaphore parsing = new Semaphore(1);

    List<ReviewRow> read(MultipartFile file) throws IOException {
        String name = Objects.toString(file.getOriginalFilename(), "").toLowerCase(Locale.ROOT);
        if (file.isEmpty() || !name.endsWith(XLSX_SUFFIX)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择已填写的 XLSX 核对表");
        }
        if (file.getSize() > MAX_FILE) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "离线核对表最大为 16 MB");
        }
        if (!parsing.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "已有核对表正在读取，请稍后重试");
        }
        try {
            return staged(file);
        } finally {
            parsing.release();
        }
    }

    private List<ReviewRow> staged(MultipartFile file) throws IOException {
        Path path = Files.createTempFile("word-offline-review-", ".xlsx");
        try {
            try (InputStream input = file.getInputStream()) {
                Files.copy(input, path, StandardCopyOption.REPLACE_EXISTING);
            }
            WorkbookArchiveBudget.check(path, MAX_EXPANDED);
            try (InputStream input = Files.newInputStream(path); XSSFWorkbook workbook = new XSSFWorkbook(input)) {
                return rows(workbook.getSheet(ComparisonWorkbookFormat.DETAILS));
            }
        } catch (IOException | POIXMLException | IllegalArgumentException | IllegalStateException failure) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "无法读取核对表，请检查文件是否损坏或受密码保护", failure);
        } finally {
            Files.deleteIfExists(path);
        }
    }

    private List<ReviewRow> rows(Sheet sheet) {
        if (sheet == null || sheet.getRow(0) == null) {
            throw missingHeaders();
        }
        if (sheet.getLastRowNum() > ComparisonWorkbookFormat.MAX_ROWS || sheet.getRow(0).getLastCellNum() > MAX_COLUMNS) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "核对表行列数超过导出范围");
        }
        Columns columns = new Columns(sheet.getRow(0));
        List<ReviewRow> result = new ArrayList<>(sheet.getLastRowNum());
        for (Row row : sheet) {
            if (row.getRowNum() == 0) {
                continue;
            }
            Cell decision = row.getCell(columns.decision);
            Cell opinion = row.getCell(columns.opinion);
            boolean unsupported = !readable(decision, false) || !readable(opinion, true);
            String conclusion = text(decision);
            String comment = text(opinion);
            if (unsupported || !conclusion.isEmpty() || !comment.isEmpty()) {
                ReviewRow item = new ReviewRow(row.getRowNum() + 1, ordinal(row.getCell(columns.ordinal)),
                    text(row.getCell(columns.id)), text(row.getCell(columns.fingerprint)), conclusion, comment);
                if (unsupported) {
                    item.error = "离线结论和意见请填写普通值，公式和错误单元格无法导入";
                }
                result.add(item);
            }
        }
        return result;
    }

    private static boolean readable(Cell cell, boolean allowNumber) {
        if (cell == null || cell.getCellType() == CellType.BLANK || cell.getCellType() == CellType.STRING) {
            return true;
        }
        return allowNumber && cell.getCellType() == CellType.NUMERIC;
    }

    private static String text(Cell cell) {
        if (cell == null) {
            return "";
        }
        if (cell.getCellType() == CellType.STRING) {
            return cell.getStringCellValue().replace("\r\n", "\n").replace('\r', '\n').trim();
        }
        return cell.getCellType() == CellType.NUMERIC ? NumberToTextConverter.toText(cell.getNumericCellValue()) : "";
    }

    private static int ordinal(Cell cell) {
        String value = text(cell);
        if (!ORDINAL.matcher(value).matches()) {
            return 0;
        }
        return Integer.parseInt(value);
    }

    private static ResponseStatusException missingHeaders() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "核对表缺少导入标识，请从比较页面重新下载支持导入的核对表");
    }

    /** 按表头认列，列交换位置时仍从同一行校验差异。@author WangYunL */
    private static final class Columns {
        final int ordinal;
        final int decision;
        final int opinion;
        final int id;
        final int fingerprint;

        private Columns(Row header) {
            Map<String, Integer> positions = new HashMap<>(MAX_COLUMNS);
            for (Cell cell : header) {
                String value = text(cell);
                if (!value.isEmpty() && positions.put(value, cell.getColumnIndex()) != null) {
                    throw missingHeaders();
                }
            }
            ordinal = position(positions, ComparisonWorkbookFormat.ORDINAL);
            decision = position(positions, ComparisonWorkbookFormat.DECISION);
            opinion = position(positions, ComparisonWorkbookFormat.OPINION);
            id = position(positions, ComparisonWorkbookFormat.CHANGE_ID);
            fingerprint = position(positions, ComparisonWorkbookFormat.FINGERPRINT);
        }

        private static int position(Map<String, Integer> positions, String header) {
            Integer index = positions.get(header);
            if (index == null) {
                throw missingHeaders();
            }
            return index.intValue();
        }
    }

    /** 只记录实际填写过的行，错误允许在预览中逐行提示。@author WangYunL */
    static final class ReviewRow {
        final int line;
        final int ordinal;
        final String id;
        final String fingerprint;
        final String decision;
        final String opinion;
        String error;

        ReviewRow(int line, int ordinal, String id, String fingerprint, String decision, String opinion) {
            this.line = line;
            this.ordinal = ordinal;
            this.id = id;
            this.fingerprint = fingerprint;
            this.decision = decision;
            this.opinion = opinion;
        }
    }
}
