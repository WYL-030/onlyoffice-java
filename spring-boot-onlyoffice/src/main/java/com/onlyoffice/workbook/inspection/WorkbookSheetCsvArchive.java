package com.onlyoffice.workbook.inspection;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onlyoffice.document.csv.CsvExcelImportSource;
import com.onlyoffice.workbook.comparison.WorkbookComparison;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** 使用原有单表导出规则逐张生成 CSV，并通过清单记录跳过的页签。@author WangYunL */
final class WorkbookSheetCsvArchive {
    private static final int MAX_SHEETS = 20;
    private static final long MAX_BYTES = 64L * 1024 * 1024;
    final String revision;
    private final Set<Integer> sheets;
    private final boolean includeHidden;
    private final char delimiter;

    private WorkbookSheetCsvArchive(String revision, Set<Integer> sheets, boolean includeHidden, char delimiter) {
        this.revision = revision;
        this.sheets = sheets;
        this.includeHidden = includeHidden;
        this.delimiter = delimiter;
    }

    static WorkbookSheetCsvArchive read(JsonNode request) {
        JsonNode selected = request.path("sheets");
        JsonNode hidden = request.path("includeHidden");
        if (!selected.isArray() || selected.isEmpty() || selected.size() > MAX_SHEETS) {
            throw bad("每次请选择 1 至 20 张工作表");
        }
        if (!hidden.isMissingNode() && !hidden.isBoolean()) {
            throw bad("隐藏行列选项必须为布尔值");
        }
        Set<Integer> indices = new LinkedHashSet<>();
        for (JsonNode item : selected) {
            boolean number = item.isIntegralNumber() && item.canConvertToInt();
            if (!number || item.intValue() < 0 || !indices.add(item.intValue())) {
                throw bad("页签编号应为非负整数且不能重复");
            }
        }
        // 归档前拒绝无效分隔符，避免把请求错误记录为单张表跳过。@author WangYunL
        JsonNode separator = request.path("separator");
        if (!separator.isMissingNode() && !separator.isTextual()) {
            throw bad("CSV 分隔符选项必须为字符串");
        }
        char delimiter = CsvExcelImportSource.delimiter(separator.asText("comma"));
        return new WorkbookSheetCsvArchive(request.path("revision").asText(), indices, hidden.asBoolean(false), delimiter);
    }

    int write(XSSFWorkbook book, Path target, ObjectMapper json) throws IOException {
        WorkbookComparison.checkWorkbook(book);
        if (sheets.stream().anyMatch(index -> index >= book.getNumberOfSheets())) {
            throw bad("选择的页签超出工作簿范围");
        }
        List<Entry> manifest = new ArrayList<>(sheets.size());
        int exported = 0;
        long written = 0;
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(target))) {
            for (int index : sheets) {
                String name = book.getSheetName(index);
                try {
                    WorkbookSheetCsv.Export csv = WorkbookSheetCsv.exportVerifiedSheet(book, index, "", includeHidden, delimiter);
                    if (csv.bytes.length > MAX_BYTES - written) {
                        manifest.add(new Entry(name, null, "归档容量不足，请分批导出"));
                        continue;
                    }
                    String filename = (index + 1) + "-" + csv.filename;
                    entry(zip, filename, csv.bytes);
                    written += csv.bytes.length;
                    exported++;
                    manifest.add(new Entry(name, filename, "已生成"));
                } catch (ResponseStatusException failure) {
                    manifest.add(new Entry(name, null, failure.getReason()));
                }
            }
            entry(zip, "处理清单.json", json.writerWithDefaultPrettyPrinter().writeValueAsBytes(manifest));
        }
        return exported;
    }

    int count() {
        return sheets.size();
    }

    private static void entry(ZipOutputStream zip, String filename, byte[] data) throws IOException {
        zip.putNextEntry(new ZipEntry(filename));
        zip.write(data);
        zip.closeEntry();
    }

    private static ResponseStatusException bad(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }

    /** 页签、对应 ZIP 条目及处理结果。@author WangYunL */
    static final class Entry {
        public final String sheet;
        public final String filename;
        public final String status;

        Entry(String sheet, String filename, String status) {
            this.sheet = sheet;
            this.filename = filename;
            this.status = status;
        }
    }
}
