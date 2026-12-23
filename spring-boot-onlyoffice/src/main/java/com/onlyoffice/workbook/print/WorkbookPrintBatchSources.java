package com.onlyoffice.workbook.print;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.MissingNode;
import com.onlyoffice.workbook.comparison.WorkbookComparisonSource;

import org.apache.poi.ss.util.CellRangeAddress;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** 从一个已冻结的工作簿复制各张可见表的打印快照。@author WangYunL */
public final class WorkbookPrintBatchSources implements Closeable {
    private static final int MIN_SHEETS = 2;
    private static final int MAX_SHEETS = 12;
    final List<WorkbookPrintSources.Sheet> sheets;

    private WorkbookPrintBatchSources(int size) {
        sheets = new ArrayList<>(size);
    }

    static List<Selection> readSelection(JsonNode request) {
        JsonNode entries = request.path("sheets");
        if (!entries.isArray() || entries.size() < MIN_SHEETS || entries.size() > MAX_SHEETS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择 " + MIN_SHEETS + " 至 " + MAX_SHEETS + " 张工作表");
        }
        List<String> ordered = new ArrayList<>(entries.size());
        Set<String> seen = new HashSet<>(entries.size());
        for (JsonNode entry : entries) {
            if (!entry.isTextual() || entry.textValue().isEmpty() || !seen.add(entry.textValue().toLowerCase(Locale.ROOT))) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "工作表名称缺失或重复");
            }
            ordered.add(entry.textValue());
        }
        Map<String, JsonNode> options = readOverrides(request.path("overrides"), ordered);
        List<Selection> selection = new ArrayList<>(ordered.size());
        for (String name : ordered) {
            selection.add(new Selection(name, options.getOrDefault(name, MissingNode.getInstance())));
        }
        return selection;
    }

    /** 版式仅属于本次选中的对应工作表，避免同一配置意外作用到其他表。@author WangYunL */
    private static Map<String, JsonNode> readOverrides(JsonNode overrides, List<String> names) {
        Map<String, JsonNode> options = new HashMap<>(names.size());
        if (overrides.isMissingNode()) {
            return options;
        }
        if (!overrides.isArray() || overrides.size() > names.size()) {
            throw invalidOverrides();
        }
        for (JsonNode entry : overrides) {
            JsonNode name = entry.path("sheet");
            String sheet = name.asText("");
            if (!name.isTextual() || !names.contains(sheet) || options.putIfAbsent(sheet, entry) != null) {
                throw invalidOverrides();
            }
        }
        return options;
    }

    private static ResponseStatusException invalidOverrides() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "临时配置只能对应本次选择中不重复的工作表");
    }

    public static WorkbookPrintBatchSources prepare(WorkbookComparisonSource source, List<Selection> selection) throws IOException {
        WorkbookPrintBatchSources batch = new WorkbookPrintBatchSources(selection.size());
        try {
            for (Selection item : selection) {
                batch.sheets.add(WorkbookPrintSources.Sheet.prepare(source, item.name, item.area, item.layout));
            }
            return batch;
        } catch (IOException | RuntimeException failure) {
            try {
                batch.close();
            } catch (IOException cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    /** 保存校验后的单表临时设置，空值代表使用工作簿原设置。@author WangYunL */
    public static final class Selection {
        /** 批量打印源的名称，仅供内部处理，不写入 JSON。@author WangYunL 2026-12-23 */
        @JsonIgnore
        public final String name;
        final CellRangeAddress area;
        final WorkbookTemporaryPrintLayout layout;

        Selection(String name, JsonNode options) {
            this.name = name;
            area = WorkbookTemporaryPrintArea.read(options.path("range"));
            layout = WorkbookTemporaryPrintLayout.read(options);
        }
    }

    @Override
    public void close() throws IOException {
        IOException first = null;
        for (WorkbookPrintSources.Sheet sheet : sheets) {
            try {
                sheet.close();
            } catch (IOException failure) {
                if (first == null) {
                    first = failure;
                } else {
                    first.addSuppressed(failure);
                }
            }
        }
        if (first != null) {
            throw first;
        }
    }
}
