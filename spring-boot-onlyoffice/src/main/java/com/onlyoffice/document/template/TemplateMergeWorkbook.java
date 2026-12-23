package com.onlyoffice.document.template;

import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.report.ReportDocumentAccess;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** 批量生成使用普通文件库的已保存 XLSX，并保留可见单元格的显示值。@author WangYunL */
@Service
class TemplateMergeWorkbook {
    private static final long MAX_WORKBOOK_BYTES = 8 * 1024L * 1024;
    private static final long MAX_UNZIPPED_BYTES = 80 * 1024L * 1024;
    private static final int MAX_ENTRIES = 4096;
    private static final int MAX_ROWS = 200;
    static final int MAX_COLUMNS = 48;
    private static final int MAX_HEADER = 64;
    private static final int MAX_TOTAL_CHARS = 260000;
    private final LocalDocumentStore documents;
    private final ReportDocumentAccess reports;

    TemplateMergeWorkbook(LocalDocumentStore documents, ReportDocumentAccess reports) {
        this.documents = documents;
        this.reports = reports;
    }

    List<LocalDocumentStore.Document> sources(boolean includeCsv) throws IOException {
        Set<String> managed = reports.managedDocumentIds();
        return documents.list().stream()
            .filter(file -> DocumentFormat.XLSX == file.format() || (includeCsv && DocumentFormat.CSV == file.format()))
            .filter(file -> !file.isInternal() && !managed.contains(file.getId()))
            .collect(Collectors.toList());
    }

    List<String> sheets(String id) throws IOException {
        return read(requireSource(id), this::visibleSheets);
    }

    Table rows(String id, String sheet, String encoding, String separator) throws IOException {
        LocalDocumentStore.Document source = requireSource(id);
        if (source.format() == DocumentFormat.CSV) {
            return TemplateMergeCsv.read(source.content(), encoding, separator);
        }
        return read(source, workbook -> {
            if (!visibleSheets(workbook).contains(sheet)) {
                throw invalid("请选择工作簿中的可见工作表");
            }
            return readSheet(workbook.getSheet(sheet));
        });
    }

    /** 每次读取来源时继续排除内部文件和受报告流程管理的材料。@author WangYunL */
    private LocalDocumentStore.Document requireSource(String id) throws IOException {
        LocalDocumentStore.Document source = documents.require(id);
        if (source.isInternal() || reports.isManagedDocument(id)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "请选择普通文件库中的数据文件");
        }
        return source;
    }

    private <T> T read(LocalDocumentStore.Document source, Function<Workbook, T> action) throws IOException {
        if (source.format() != DocumentFormat.XLSX) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "批量生成的数据源仅支持 XLSX");
        }
        if (source.getSize() > MAX_WORKBOOK_BYTES) {
            throw tooLarge();
        }
        Path snapshot = documents.snapshot(source, UUID.randomUUID().toString().replace("-", ""));
        try {
            documents.validateOfficeSource(snapshot, DocumentFormat.XLSX);
            requireLimits(snapshot);
            try (Workbook workbook = WorkbookFactory.create(snapshot.toFile(), null, true)) {
                return action.apply(workbook);
            } catch (IOException | IllegalArgumentException failure) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "该 Excel 工作簿无法读取", failure);
            }
        } finally {
            Files.deleteIfExists(snapshot);
        }
    }

    /** 打开 POI 前限制工作簿的实际大小与包内目录申报的展开量。@author WangYunL */
    private void requireLimits(Path path) throws IOException {
        if (Files.size(path) > MAX_WORKBOOK_BYTES) {
            throw tooLarge();
        }
        try (ZipFile file = new ZipFile(path.toFile())) {
            if (file.size() > MAX_ENTRIES) {
                throw tooLarge();
            }
            long remaining = MAX_UNZIPPED_BYTES;
            Enumeration<? extends ZipEntry> entries = file.entries();
            while (entries.hasMoreElements()) {
                long size = entries.nextElement().getSize();
                if (size < 0 || size > remaining) {
                    throw tooLarge();
                }
                remaining -= size;
            }
        }
    }

    private List<String> visibleSheets(Workbook workbook) {
        List<String> names = new ArrayList<>(workbook.getNumberOfSheets());
        for (int index = 0; index < workbook.getNumberOfSheets(); index++) {
            if (!workbook.isSheetHidden(index) && !workbook.isSheetVeryHidden(index)) {
                names.add(workbook.getSheetName(index));
            }
        }
        return names;
    }

    private Table readSheet(Sheet sheet) {
        DataFormatter formatter = new DataFormatter(Locale.SIMPLIFIED_CHINESE);
        formatter.setUseCachedValuesForFormulaCells(true);
        Row heading = sheet.getRow(0);
        List<String> headers = readHeaders(heading, formatter);
        List<DataRow> records = new ArrayList<>();
        int characters = 0;
        for (Row row : sheet) {
            if (row.getRowNum() == 0 || row.getZeroHeight()) {
                continue;
            }
            List<String> values = readRow(row, formatter, headers.size());
            if (values.stream().allMatch(String::isEmpty)) {
                continue;
            }
            characters += values.stream().mapToInt(String::length).sum();
            checkRecordLimit(records.size(), characters);
            records.add(new DataRow(row.getRowNum() + 1, values));
        }
        return new Table(headers, records);
    }

    private List<String> readHeaders(Row row, DataFormatter formatter) {
        if (row == null || row.getLastCellNum() <= 0 || row.getLastCellNum() > MAX_COLUMNS) {
            throw invalid("请在工作表首行填写列名，最多 48 列");
        }
        return requireHeaders(readRow(row, formatter, row.getLastCellNum()));
    }

    /** CSV 与工作表共用列名唯一性和长度规则。@author WangYunL */
    static List<String> requireHeaders(List<String> headers) {
        for (int index = headers.size() - 1; index > 0 && headers.get(index).trim().isEmpty(); index--) {
            headers.remove(index);
        }
        Set<String> names = new HashSet<>(headers.size());
        for (int index = 0; index < headers.size(); index++) {
            String label = headers.get(index).trim();
            if (label.isEmpty() || label.length() > MAX_HEADER || !names.add(label)) {
                throw invalid("首行第 " + (index + 1) + " 列的名称为空、重复或过长");
            }
            headers.set(index, label);
        }
        return headers;
    }

    static void checkRecordLimit(int rows, int characters) {
        if (rows >= MAX_ROWS || characters > MAX_TOTAL_CHARS) {
            throw invalid("每份数据表最多读取 200 行，请拆分较大的数据表");
        }
    }

    private List<String> readRow(Row row, DataFormatter formatter, int columns) {
        List<String> values = new ArrayList<>(columns);
        for (int index = 0; index < columns; index++) {
            values.add(cellText(row.getCell(index), formatter));
        }
        for (int index = columns; index < row.getLastCellNum(); index++) {
            if (!cellText(row.getCell(index), formatter).trim().isEmpty()) {
                throw invalid("第 " + (row.getRowNum() + 1) + " 行包含没有列名的数据");
            }
        }
        return values;
    }

    private String cellText(Cell cell, DataFormatter formatter) {
        if (cell == null) {
            return "";
        }
        CellType type = cell.getCellType();
        CellType result = type == CellType.FORMULA ? cell.getCachedFormulaResultType() : type;
        boolean missingFormula = type == CellType.FORMULA && missingCachedValue((XSSFCell) cell, result);
        if (missingFormula || result == CellType.ERROR) {
            throw invalid("单元格 " + cell.getAddress() + " 存在错误或缺少已保存的公式结果");
        }
        String value = formatter.formatCellValue(cell);
        if (value.length() > TemplateMergeRequest.MAX_VALUE) {
            throw invalid("单元格 " + cell.getAddress() + " 的内容过长");
        }
        return value;
    }

    private boolean missingCachedValue(XSSFCell cell, CellType result) {
        String stored = cell.getRawValue();
        return stored == null || (stored.isEmpty() && result != CellType.STRING);
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, message);
    }

    private static ResponseStatusException tooLarge() {
        return new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "工作簿超过批量填充读取上限");
    }

    /** 首行列名与带实际 Excel 行号的记录。@author WangYunL */
    static final class Table {
        public final List<String> columns;
        public final List<DataRow> rows;

        Table(List<String> columns, List<DataRow> rows) {
            this.columns = columns;
            this.rows = rows;
        }
    }

    /** 一条预览记录按列保留显示值及源行号。@author WangYunL */
    static final class DataRow {
        public final int number;
        public final List<String> values;

        DataRow(int number, List<String> values) {
            this.number = number;
            this.values = values;
        }
    }
}
