package com.onlyoffice.document.csv;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.onlyoffice.document.storage.DocumentDigest;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.springframework.http.HttpStatus;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** CSV 预览和生成工作簿共用一次有界解码与分列规则。@author WangYunL */
public final class CsvExcelImportSource {
    private static final int MAX_FILE_BYTES = 2 * 1024 * 1024;
    private static final int MAX_ROWS = 20000;
    private static final int MAX_COLUMNS = 128;
    private static final int MAX_CELLS = 60000;
    private static final int MAX_CELL_LENGTH = 32767;
    private static final int PREVIEW_ROWS = 8;
    private static final int TABLE_PAGE_ROWS = 30;
    private static final int MAX_SEARCH_CHARS = 160;
    private static final int PREVIEW_CHARS = 180;
    private static final int XML_NONCHARACTER_START = 0xfffe;
    private static final int XML_NONCHARACTER_END = 0xffff;
    private static final String BOM = "\uFEFF";
    private static final List<String> ENCODINGS = Arrays.asList("UTF-8", "GB18030", "UTF-16LE", "UTF-16BE");
    /** 解析后的 CSV 记录，仅供内部处理，不写入 JSON。@author WangYunL 2026-12-23 */
    @JsonIgnore
    public final List<List<String>> rows;
    @JsonIgnore
    public final int columns;
    @JsonIgnore
    public final String fingerprint;

    private CsvExcelImportSource(List<List<String>> rows, int columns, String fingerprint) {
        this.rows = rows;
        this.columns = columns;
        this.fingerprint = fingerprint;
    }

    public static CsvExcelImportSource read(MultipartFile file, String encoding, String separator) throws IOException {
        if (file.getSize() > MAX_FILE_BYTES) {
            throw tooLarge("CSV 文件最多 2 MiB");
        }
        return read(file.getBytes(), encoding, separator);
    }

    /** 文件库已授权的 CSV 与本地导入复用相同的分列、编码和引号规则。@author WangYunL */
    public static CsvExcelImportSource read(byte[] bytes, String encoding, String separator) {
        if (!ENCODINGS.contains(encoding)) {
            throw invalid("请选择支持的 CSV 编码");
        }
        char delimiter = delimiter(separator);
        if (bytes.length > MAX_FILE_BYTES) {
            throw tooLarge("CSV 文件最多 2 MiB");
        }
        String text = decode(bytes, encoding);
        List<List<String>> rows = new ArrayList<>();
        int columns = 0;
        int cells = 0;
        boolean hasData = false;
        CSVFormat format = CSVFormat.RFC4180.withDelimiter(delimiter);
        try (CSVParser parser = CSVParser.parse(text, format)) {
            for (CSVRecord record : parser) {
                cells += record.size();
                if (rows.size() >= MAX_ROWS || record.size() > MAX_COLUMNS || cells > MAX_CELLS) {
                    throw tooLarge("CSV 最多 20000 行、128 列、60000 个单元格");
                }
                List<String> row = new ArrayList<>(record.size());
                for (String field : record) {
                    validateCell(field);
                    hasData |= !field.isEmpty();
                    row.add(field);
                }
                rows.add(row);
                columns = Math.max(columns, row.size());
            }
        } catch (IOException | IllegalStateException malformed) {
            throw invalid("CSV 分列失败，请检查引号和分隔符");
        }
        if (!hasData) {
            throw invalid("CSV 文件没有可导入的数据");
        }
        String fingerprint = DocumentDigest.sha256(separator + "\n" + text);
        return new CsvExcelImportSource(rows, columns, fingerprint);
    }

    private static String decode(byte[] bytes, String encoding) {
        try {
            String text = Charset.forName(encoding).newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
            return text.startsWith(BOM) ? text.substring(1) : text;
        } catch (CharacterCodingException invalidEncoding) {
            throw invalid("无法按所选编码读取 CSV，请更换编码");
        }
    }

    /** 在 CSV 解析后选取逻辑记录，避免把带换行的引号字段拆成两条。@author WangYunL */
    CsvExcelImportSource startingAt(int firstRow) {
        requireRecord(firstRow);
        if (firstRow == 1) {
            return this;
        }
        List<List<String>> selection = rows.subList(firstRow - 1, rows.size());
        if (selection.stream().flatMap(List::stream).allMatch(String::isEmpty)) {
            throw invalid("起始记录之后没有可导入的数据");
        }
        int selectedColumns = selection.stream().mapToInt(List::size).max().orElse(0);
        String selectedFingerprint = DocumentDigest.sha256(fingerprint + "\n" + firstRow);
        return new CsvExcelImportSource(selection, selectedColumns, selectedFingerprint);
    }

    private static void validateCell(String value) {
        if (value.length() > MAX_CELL_LENGTH) {
            throw tooLarge("单个单元格最多 32767 字符");
        }
        if (value.codePoints().anyMatch(code -> code == 0 || code == XML_NONCHARACTER_START || code == XML_NONCHARACTER_END)) {
            throw invalid("CSV 含有 Excel 不支持的字符，请检查文件及编码");
        }
    }

    /** 导入与工作表导出使用同一套分隔符名称。@author WangYunL */
    public static char delimiter(String name) {
        switch (name) {
            case "comma": return ',';
            case "tab": return '\t';
            case "semicolon": return ';';
            case "pipe": return '|';
            default: throw invalid("请选择支持的 CSV 分隔符");
        }
    }

    Preview preview() {
        return preview(0, PREVIEW_ROWS);
    }

    /** 按逻辑记录返回当前表格页，保留总行和总列数。@author WangYunL */
    public TablePage tablePage(int firstRow) {
        requireRecord(firstRow);
        return new TablePage(preview(firstRow - 1, TABLE_PAGE_ROWS), previewCells(rows.get(0)));
    }

    /** 查找未截断的原始字段，返回和表格预览一致的源记录号。@author WangYunL */
    List<Integer> matchRecords(String query, int column, boolean useHeadings) {
        if (column < 0 || column > columns || query.length() > MAX_SEARCH_CHARS || query.trim().isEmpty()) {
            throw invalid("请选择有效的列并输入查找文字");
        }
        String needle = searchable(query.trim());
        List<Integer> matches = new ArrayList<>();
        for (int index = useHeadings ? 1 : 0; index < rows.size(); index++) {
            List<String> row = rows.get(index);
            boolean match = column == 0 ? row.stream().anyMatch(value -> searchable(value).contains(needle))
                : column <= row.size() && searchable(row.get(column - 1)).contains(needle);
            if (match) {
                matches.add(index + 1);
            }
        }
        return matches;
    }

    private static String searchable(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
    }

    /** 从源记录构造导出内容，避免使用预览中已经节选的单元格。@author WangYunL */
    public CsvExcelImportSource selectMatches(List<Integer> matches, boolean headings) {
        if (matches.isEmpty()) {
            throw invalid("没有可导出的匹配记录");
        }
        List<List<String>> selection = new ArrayList<>(matches.size() + 1);
        if (headings) {
            selection.add(rows.get(0));
        }
        for (int record : matches) {
            selection.add(rows.get(record - 1));
        }
        return new CsvExcelImportSource(selection, columns, fingerprint);
    }

    private void requireRecord(int firstRow) {
        if (firstRow < 1 || firstRow > rows.size()) {
            throw invalid("起始记录须在 1 到 " + rows.size() + " 之间");
        }
    }

    private Preview preview(int start, int count) {
        List<List<String>> sample = new ArrayList<>();
        for (List<String> source : rows.subList(start, Math.min(rows.size(), start + count))) {
            sample.add(previewCells(source));
        }
        return new Preview(rows.size(), columns, sample);
    }

    private static List<String> previewCells(List<String> source) {
        List<String> values = new ArrayList<>(source.size());
        for (String value : source) {
            if (value.length() > PREVIEW_CHARS) {
                int end = Character.isHighSurrogate(value.charAt(PREVIEW_CHARS - 1)) ? PREVIEW_CHARS - 1 : PREVIEW_CHARS;
                values.add(value.substring(0, end) + "…");
            } else {
                values.add(value);
            }
        }
        return values;
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private static ResponseStatusException tooLarge(String message) {
        return new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, message);
    }

    /** 返回有界示例，不传回整个源文件。@author WangYunL */
    static final class Preview {
        public final int rows;
        public final int columns;
        public final List<List<String>> sample;

        Preview(int rows, int columns, List<List<String>> sample) {
            this.rows = rows;
            this.columns = columns;
            this.sample = sample;
        }
    }

    /** 表格页携带同一源文件的首条记录与分页容量，供固定表头及按记录定位使用。@author WangYunL */
    public static final class TablePage {
        public final int rows;
        public final int columns;
        public final int pageSize = TABLE_PAGE_ROWS;
        public final List<List<String>> sample;
        public final List<String> headings;

        TablePage(Preview page, List<String> headings) {
            this.rows = page.rows;
            this.columns = page.columns;
            this.sample = page.sample;
            this.headings = headings;
        }
    }
}
