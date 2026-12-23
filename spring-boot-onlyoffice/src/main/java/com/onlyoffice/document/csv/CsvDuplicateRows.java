package com.onlyoffice.document.csv;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 使用 CSV 完整字段元组精确查重，以逻辑记录号标记重复组并选择导出记录。
 *
 * @author WangYunL
 * @since 2026-12-19
 */
public final class CsvDuplicateRows {
    private static final Pattern BLANK = Pattern.compile("\\s*", Pattern.UNICODE_CHARACTER_CLASS);
    private static final int PREVIEW_FIELDS = 3;
    private static final int PREVIEW_CHARACTERS = 40;
    public final List<Match> duplicates = new ArrayList<>();
    public final int groups;
    public final int checked;
    public final int skipped;
    private final int firstDataRow;
    private final int recordCount;

    /**
     * 按原稿顺序记录各键首次出现的位置并统计实际重复的组数。
     *
     * @param source 已按用户选定编码及分隔符解析的完整 CSV
     * @param request 查重列及表头设置
     * @author WangYunL
     * @since 2026-12-19
     */
    public CsvDuplicateRows(CsvExcelImportSource source, CsvDuplicateRequest request) {
        int[] columns = request.columnIndices(source.columns);
        firstDataRow = request.headings ? 2 : 1;
        recordCount = source.rows.size();
        Map<List<String>, Integer> firstRows = new HashMap<>(recordCount);
        BitSet repeated = new BitSet(recordCount + 1);
        int missing = 0;
        for (int row = firstDataRow; row <= recordCount; row++) {
            List<String> key = key(source.rows.get(row - 1), columns);
            if (key == null) {
                missing++;
                continue;
            }
            Integer first = firstRows.putIfAbsent(key, row);
            if (first != null) {
                repeated.set(first);
                duplicates.add(new Match(first, row, key));
            }
        }
        skipped = missing;
        checked = recordCount - firstDataRow + 1 - skipped;
        groups = repeated.cardinality();
    }

    /**
     * 组合键保留原文大小写、空白和前导零，字段边界由列表本身区分。
     *
     * @param record 一条完整的 CSV 逻辑记录
     * @param columns 已校验的零基列索引
     * @return 完整字段元组，任一列缺失或全为空白时返回 null
     * @author WangYunL
     * @since 2026-12-19
     */
    private static List<String> key(List<String> record, int[] columns) {
        List<String> parts = new ArrayList<>(columns.length);
        for (int column : columns) {
            if (column >= record.size() || BLANK.matcher(record.get(column)).matches()) {
                return null;
            }
            parts.add(record.get(column));
        }
        return parts;
    }

    /**
     * 先标记重复记录，再按源记录号遍历，保留交错重复组的原始顺序。
     *
     * @param duplicatesOnly 为 true 时包含各重复组首条和后续记录，为 false 时仅排除重复组后续记录
     * @return 供导出器提取的逻辑记录号，表头由导出器另行添加
     * @throws ResponseStatusException 无重复记录时返回 HTTP 400
     * @author WangYunL
     * @since 2026-12-19
     */
    public List<Integer> selection(boolean duplicatesOnly) {
        if (duplicates.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "当前查重列没有重复记录");
        }
        BitSet marked = new BitSet(recordCount + 1);
        for (Match match : duplicates) {
            marked.set(match.row);
            if (duplicatesOnly) {
                marked.set(match.first);
            }
        }
        List<Integer> records = new ArrayList<>();
        for (int row = firstDataRow; row <= recordCount; row++) {
            if (marked.get(row) == duplicatesOnly) {
                records.add(row);
            }
        }
        return records;
    }

    /**
     * 对应一条后续重复记录和同组首条记录。
     *
     * @author WangYunL
     * @since 2026-12-19
     */
    static final class Match {
        public final int first;
        public final int row;
        public final List<String> keyPreview;

        /**
         * 记录从 1 起算的源记录号。
         *
         * @param first 该组首次出现的逻辑记录号
         * @param row 本次重复的逻辑记录号
         * @param key 用于精确判断的完整组合键，返回给列表时只取前三列的节选
         * @author WangYunL
         * @since 2026-12-19
         */
        private Match(int first, int row, List<String> key) {
            this.first = first;
            this.row = row;
            int previewSize = Math.min(key.size(), PREVIEW_FIELDS);
            keyPreview = new ArrayList<>(previewSize);
            for (int index = 0; index < previewSize; index++) {
                String value = key.get(index);
                int length = value.codePointCount(0, value.length());
                keyPreview.add(length <= PREVIEW_CHARACTERS ? value
                    : value.substring(0, value.offsetByCodePoints(0, PREVIEW_CHARACTERS)) + "…");
            }
        }
    }
}
