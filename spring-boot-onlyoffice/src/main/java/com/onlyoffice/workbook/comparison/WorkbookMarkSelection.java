package com.onlyoffice.workbook.comparison;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;

/** 从已核验的比较清单中选取导出项，保留用户当前清单的顺序。@author WangYunL */
final class WorkbookMarkSelection {
    private WorkbookMarkSelection() {
    }

    static List<WorkbookComparisonResult.Change> select(JsonNode indexes, List<WorkbookComparisonResult.Change> changes) {
        if (indexes == null) {
            return changes;
        }
        if (!indexes.isArray() || indexes.size() == 0 || indexes.size() > changes.size()) {
            throw invalid();
        }
        List<WorkbookComparisonResult.Change> selected = new ArrayList<>(indexes.size());
        BitSet used = new BitSet(changes.size());
        for (JsonNode value : indexes) {
            if (!value.isIntegralNumber() || !value.canConvertToInt()) {
                throw invalid();
            }
            int index = value.intValue();
            if (index < 0 || index >= changes.size() || used.get(index)) {
                throw invalid();
            }
            used.set(index);
            selected.add(changes.get(index));
        }
        return selected;
    }

    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "筛选标记范围无效，请重新选择差异");
    }
}
