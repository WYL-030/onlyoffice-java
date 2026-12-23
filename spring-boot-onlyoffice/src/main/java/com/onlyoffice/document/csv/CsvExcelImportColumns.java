package com.onlyoffice.document.csv;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 按源列编号定义输出坐标，跳过取消选择的源列。@author WangYunL */
public final class CsvExcelImportColumns {
    private final List<Integer> order;
    private final int[] positions;

    private CsvExcelImportColumns(List<Integer> order, int width) {
        this.order = order;
        positions = new int[width];
        if (order.isEmpty()) {
            for (int index = 0; index < width; index++) {
                positions[index] = index;
            }
        } else {
            Arrays.fill(positions, -1);
            for (int index = 0; index < order.size(); index++) {
                positions[order.get(index) - 1] = index;
            }
        }
    }

    public static CsvExcelImportColumns read(List<Integer> requested, int width) {
        if (requested == null) {
            return new CsvExcelImportColumns(Collections.emptyList(), width);
        }
        if (requested.isEmpty() || requested.size() > width) {
            throw invalid();
        }
        Set<Integer> seen = new HashSet<>(requested.size());
        boolean original = requested.size() == width;
        for (int index = 0; index < requested.size(); index++) {
            Integer column = requested.get(index);
            if (!include(seen, column, width)) {
                throw invalid();
            }
            original &= column == index + 1;
        }
        return new CsvExcelImportColumns(original ? Collections.emptyList() : new ArrayList<>(requested), width);
    }

    private static boolean include(Set<Integer> seen, Integer column, int width) {
        return column != null && column >= 1 && column <= width && seen.add(column);
    }

    int target(int index) {
        return positions[index];
    }

    /** 数值设置必须属于导入列，数值类型本身继续按源列判断。@author WangYunL */
    void validateNumeric(Set<Integer> numeric) {
        if (numeric.stream().anyMatch(column -> target(column - 1) < 0)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "数值列须包含在导入列中");
        }
    }

    /** 原顺序的请求保留旧结果标识，其余顺序参与幂等计算。@author WangYunL */
    public String identitySuffix() {
        return order.isEmpty() ? "" : "\ncolumn-order\n" + order;
    }

    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "导入列须在 CSV 列范围内，至少选一列且不能重复");
    }
}
