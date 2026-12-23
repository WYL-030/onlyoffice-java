package com.onlyoffice.workbook.comparison.export;

import com.onlyoffice.workbook.comparison.WorkbookComparisonCell;
import com.onlyoffice.workbook.comparison.WorkbookComparisonResult;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** 与页面差额口径一致，只计算双侧均有保存数值的变化。@author WangYunL */
final class WorkbookDifferenceMetrics {
    private static final int PERCENT_SCALE = 8;
    final BigDecimal delta;
    final BigDecimal rate;

    private WorkbookDifferenceMetrics(BigDecimal delta, BigDecimal rate) {
        this.delta = delta;
        this.rate = rate;
    }

    static WorkbookDifferenceMetrics from(WorkbookComparisonResult.Change change) {
        BigDecimal original = number(change.before);
        BigDecimal revised = number(change.after);
        if (original == null || revised == null || original.compareTo(revised) == 0) {
            return null;
        }
        BigDecimal delta = revised.subtract(original);
        BigDecimal rate = original.signum() == 0 ? null : delta.divide(original.abs(), PERCENT_SCALE, RoundingMode.HALF_UP);
        return new WorkbookDifferenceMetrics(delta, rate);
    }

    private static BigDecimal number(WorkbookComparisonCell cell) {
        return cell != null && "number".equals(cell.type) ? new BigDecimal(cell.value) : null;
    }
}
