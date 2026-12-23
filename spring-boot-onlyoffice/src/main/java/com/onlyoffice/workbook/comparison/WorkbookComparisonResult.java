package com.onlyoffice.workbook.comparison;

import com.fasterxml.jackson.annotation.JsonInclude;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** 保存有序的工作表与差异明细，超过响应预算时整次比较返回明确错误。@author WangYunL */
public final class WorkbookComparisonResult {
    private static final int MAX_CHANGES = 12000;
    private static final long MAX_RESULT_TEXT = 1500000;
    public final String originalName;
    public final String revisedName;
    public String revision;
    public final List<SheetPair> sheets = new ArrayList<>();
    public final List<Change> changes = new ArrayList<>();
    public final List<String> originalSheets = new ArrayList<>();
    public final List<String> revisedSheets = new ArrayList<>();
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public RecordSummary recordSummary;
    private long textLength;
    /** 显式回报已启用的局部比较，避免旧服务的全量结果被当作局部结果。@author WangYunL */
    @JsonInclude(JsonInclude.Include.NON_DEFAULT)
    public boolean selectedSheetsOnly;

    public WorkbookComparisonResult(String originalName, String revisedName) {
        this.originalName = originalName;
        this.revisedName = revisedName;
    }

    public SheetPair sheet(String before, String after) {
        SheetPair pair = new SheetPair(sheets.size(), before, after, false);
        sheets.add(pair);
        return pair;
    }

    /** 按实际所在的一侧查找工作表，人工配对可以把不同名称映射到同一组。@author WangYunL */
    public SheetPair sheetFor(String name, boolean original) {
        if (name == null) {
            return null;
        }
        String key = name.toLowerCase(Locale.ROOT);
        for (SheetPair pair : sheets) {
            String candidate = original ? pair.originalName : pair.revisedName;
            if (candidate != null && candidate.toLowerCase(Locale.ROOT).equals(key)) {
                return pair;
            }
        }
        return null;
    }

    public boolean includesSheet(String name, boolean original) {
        return !selectedSheetsOnly || sheetFor(name, original) != null;
    }

    /** 全局定义使用单独的清单分组，不占用实际工作表名称。@author WangYunL */
    SheetPair workbookGroup() {
        SheetPair pair = new SheetPair(sheets.size(), null, null, true);
        sheets.add(pair);
        return pair;
    }

    /** 地址模式继续使用单一位置，编号模式附带两侧的独立坐标。@author WangYunL */
    public void add(SheetPair pair, String kind, String address, String label, WorkbookComparisonCell before,
             WorkbookComparisonCell after) {
        add(pair, new Change(pair.id, kind, address, label, before, after, null, null));
    }

    public void addRecord(SheetPair pair, String kind, String label, WorkbookComparisonCell before, WorkbookComparisonCell after,
                   RecordLocation record) {
        add(pair, new Change(pair.id, kind, null, label, before, after, record, null));
    }

    /** 工作表规则的两侧范围可以不同，独立保存实际位置。@author WangYunL */
    public void addRange(SheetPair pair, String kind, String label, WorkbookComparisonCell before, WorkbookComparisonCell after,
                  RangeLocation range) {
        addRange(pair, kind, null, label, before, after, range);
    }

    public void addRange(SheetPair pair, String kind, String address, String label, WorkbookComparisonCell before,
                  WorkbookComparisonCell after, RangeLocation range) {
        add(pair, new Change(pair.id, kind, address, label, before, after, null, range));
    }

    private void add(SheetPair pair, Change change) {
        textLength += change.textLength();
        if (changes.size() >= MAX_CHANGES || textLength > MAX_RESULT_TEXT) {
            throw tooLarge("工作簿差异过多，请缩小比较范围后重试");
        }
        changes.add(change);
        pair.count++;
    }

    public static ResponseStatusException tooLarge(String message) {
        return new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, message);
    }

    /** 工作表按名称配对，响应内的序号只用于关联差异与工作表。@author WangYunL */
    public static final class SheetPair {
        public final int id;
        public final String originalName;
        public final String revisedName;
        @JsonInclude(JsonInclude.Include.NON_DEFAULT)
        public final boolean workbookScope;
        public int count;

        SheetPair(int id, String originalName, String revisedName, boolean workbookScope) {
            this.id = id;
            this.originalName = originalName;
            this.revisedName = revisedName;
            this.workbookScope = workbookScope;
        }
    }

    /** 结构项使用可选地址，单元格项始终携带标准 A1 地址。@author WangYunL */
    public static final class Change {
        public final int sheetId;
        public final String kind;
        public final String address;
        public final String label;
        public final WorkbookComparisonCell before;
        public final WorkbookComparisonCell after;
        @JsonInclude(JsonInclude.Include.NON_NULL)
        public final RecordLocation record;
        @JsonInclude(JsonInclude.Include.NON_NULL)
        public final RangeLocation range;

        Change(int sheetId, String kind, String address, String label, WorkbookComparisonCell before, WorkbookComparisonCell after,
               RecordLocation record, RangeLocation range) {
            this.sheetId = sheetId;
            this.kind = kind;
            this.address = address;
            this.label = label;
            this.before = before;
            this.after = after;
            this.record = record;
            this.range = range;
        }

        long textLength() {
            long length = (before == null ? 0 : before.textLength()) + (after == null ? 0 : after.textLength());
            return length + (record == null ? 0 : record.textLength()) + (range == null ? 0 : range.textLength());
        }
    }

    /** 应用范围保留 XLSX 的多个区域，新增或删除规则时一侧为空。@author WangYunL */
    public static final class RangeLocation {
        public final String originalAddress;
        public final String revisedAddress;
        @JsonInclude(JsonInclude.Include.NON_NULL)
        public final String originalSheet;
        @JsonInclude(JsonInclude.Include.NON_NULL)
        public final String revisedSheet;
        private final boolean ownSheets;

        public RangeLocation(String originalAddress, String revisedAddress) {
            this(originalAddress, revisedAddress, null, null, false);
        }

        public RangeLocation(String originalAddress, String revisedAddress, String originalSheet, String revisedSheet) {
            this(originalAddress, revisedAddress, originalSheet, revisedSheet, true);
        }

        private RangeLocation(String originalAddress, String revisedAddress, String originalSheet, String revisedSheet,
                              boolean ownSheets) {
            this.originalAddress = originalAddress;
            this.revisedAddress = revisedAddress;
            this.originalSheet = originalSheet;
            this.revisedSheet = revisedSheet;
            this.ownSheets = ownSheets;
        }

        /** 双侧实际工作表可独立于差异所在分组，即使某一侧没有位置。@author WangYunL */
        boolean hasOwnSheets() {
            return ownSheets;
        }

        long textLength() {
            return length(originalAddress) + length(revisedAddress) + length(originalSheet) + length(revisedSheet);
        }

        private static int length(String text) {
            return text == null ? 0 : text.length();
        }
    }

    /** 编号模式同时返回匹配总数与受到变更影响的记录数。@author WangYunL */
    public static final class RecordSummary {
        public final List<String> fields;
        public int matched;
        public int changed;
        public int added;
        public int removed;
        @JsonInclude(JsonInclude.Include.NON_DEFAULT)
        public boolean ignoreKeyCase;
        @JsonInclude(JsonInclude.Include.NON_DEFAULT)
        public boolean matchNumericText;
        @JsonInclude(JsonInclude.Include.NON_EMPTY)
        public Set<String> compareFields;

        public RecordSummary(List<String> fields) {
            this.fields = fields;
        }
    }

    /** 行级变化携带行号，字段值变化则携带两份工作表里的真实 A1 地址。@author WangYunL */
    public static final class RecordLocation {
        public final String key;
        public final String field;
        public final String originalAddress;
        public final String revisedAddress;
        final int originalRow;
        final int revisedRow;
        final Set<Integer> markedColumns;

        public RecordLocation(String key, String field, String originalAddress, String revisedAddress) {
            this(key, field, originalAddress, revisedAddress, 0, 0, null);
        }

        private RecordLocation(String key, String field, String originalAddress, String revisedAddress, int originalRow, int revisedRow,
                               Set<Integer> markedColumns) {
            this.key = key;
            this.field = field;
            this.originalAddress = originalAddress;
            this.revisedAddress = revisedAddress;
            this.originalRow = originalRow;
            this.revisedRow = revisedRow;
            this.markedColumns = markedColumns;
        }

        /** 数据层保存真实行号，显示用文本单独提供给原有界面。@author WangYunL */
        public static RecordLocation wholeRow(String key, int row, boolean original, Set<Integer> markedColumns) {
            String label = "第 " + row + " 行";
            return new RecordLocation(key, null, original ? label : null, original ? null : label,
                original ? row : 0, original ? 0 : row, markedColumns);
        }

        long textLength() {
            return length(key) + length(field) + length(originalAddress) + length(revisedAddress);
        }

        private static int length(String text) {
            return text == null ? 0 : text.length();
        }
    }
}
