package com.onlyoffice.workbook.comparison.record;

import org.apache.poi.ss.util.CellAddress;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 用正式比较的编号索引统计匹配范围，保留少量独有记录作为核对样例。@author WangYunL */
final class WorkbookRecordMatchOverview {
    private static final int SAMPLE_LIMIT = 10;
    public final int matched;
    public final int originalOnly;
    public final int revisedOnly;
    public final List<Sample> originalSamples;
    public final List<Sample> revisedSamples;

    WorkbookRecordMatchOverview(WorkbookRecordTable original, WorkbookRecordTable revised, String firstKey) {
        originalSamples = samples(original, revised, firstKey);
        revisedSamples = samples(revised, original, firstKey);
        matched = (int) original.entries.keySet().stream().filter(revised.entries::containsKey).count();
        originalOnly = original.entries.size() - matched;
        revisedOnly = revised.entries.size() - matched;
    }

    private static List<Sample> samples(WorkbookRecordTable source, WorkbookRecordTable other, String firstKey) {
        List<Sample> result = new ArrayList<>(SAMPLE_LIMIT);
        int column = source.columns.get(firstKey);
        for (Map.Entry<List<String>, WorkbookRecordTable.Entry> entry : source.entries.entrySet()) {
            if (!other.entries.containsKey(entry.getKey())) {
                WorkbookRecordTable.Entry row = entry.getValue();
                result.add(new Sample(row.key, new CellAddress(row.row - 1, column).formatAsString()));
                if (result.size() == SAMPLE_LIMIT) {
                    break;
                }
            }
        }
        return result;
    }

    /** 样例按源表顺序显示，定位到组合编号的首列。@author WangYunL */
    static final class Sample {
        public final String key;
        public final String address;

        Sample(String key, String address) {
            this.key = key;
            this.address = address;
        }
    }
}
