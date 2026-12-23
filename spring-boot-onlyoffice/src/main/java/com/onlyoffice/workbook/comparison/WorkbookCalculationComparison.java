package com.onlyoffice.workbook.comparison;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTCalcPr;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

/** 比较 XLSX 保存的工作簿计算行为，不执行公式或修改文件。@author WangYunL */
final class WorkbookCalculationComparison {
    static final String KIND = "workbook-calculation";
    private static final long DEFAULT_ITERATIONS = 100L;
    private static final double DEFAULT_DELTA = 0.001;

    private WorkbookCalculationComparison() {
    }

    static void compare(WorkbookComparisonResult result, XSSFWorkbook original, XSSFWorkbook revised) {
        Map<String, String> before = settings(original);
        Map<String, String> after = settings(revised);
        WorkbookComparisonResult.SheetPair scope = null;
        for (Map.Entry<String, String> item : before.entrySet()) {
            String next = after.get(item.getKey());
            if (!item.getValue().equals(next)) {
                if (scope == null) {
                    scope = result.sheets.stream().filter(pair -> pair.workbookScope).findFirst().orElseGet(result::workbookGroup);
                }
                result.add(scope, KIND, null, item.getKey(),
                    WorkbookComparisonCell.structure(item.getValue()), WorkbookComparisonCell.structure(next));
            }
        }
    }

    /** 使用 OOXML 有效默认值，来源应用写法不同但行为等价时不重复报差异。@author WangYunL */
    private static Map<String, String> settings(XSSFWorkbook book) {
        CTCalcPr calculation = book.getCTWorkbook().getCalcPr();
        Map<String, String> settings = new LinkedHashMap<>(12);
        settings.put("日期系统", book.isDate1904() ? "1904 日期系统" : "1900 日期系统");
        settings.put("重算模式", calculationMode(calculation));
        settings.put("保存时重算", status(calculation == null || calculation.getCalcOnSave()));
        settings.put("打开时完整重算", status(calculation != null && calculation.getFullCalcOnLoad()));
        settings.put("强制完整重算", status(calculation != null && calculation.getForceFullCalc()));
        settings.put("计算精度", calculation == null || calculation.getFullPrecision() ? "使用完整精度" : "按显示精度计算");
        settings.put("迭代计算", iterations(calculation));
        return settings;
    }

    private static String calculationMode(CTCalcPr calculation) {
        String mode = calculation == null || calculation.getCalcMode() == null ? "auto" : calculation.getCalcMode().toString();
        switch (mode) {
            case "auto":
                return "自动";
            case "autoNoTable":
                return "自动（数据表除外）";
            case "manual":
                return "手动";
            default:
                return mode;
        }
    }

    private static String status(boolean enabled) {
        return enabled ? "开启" : "关闭";
    }

    /** 仅在迭代启用时比较次数和收敛阈值。@author WangYunL */
    private static String iterations(CTCalcPr calculation) {
        if (calculation == null || !calculation.getIterate()) {
            return "关闭";
        }
        long count = calculation.isSetIterateCount() ? calculation.getIterateCount() : DEFAULT_ITERATIONS;
        double delta = calculation.isSetIterateDelta() ? calculation.getIterateDelta() : DEFAULT_DELTA;
        String limit = Double.isFinite(delta) ? BigDecimal.valueOf(delta).stripTrailingZeros().toString() : Double.toString(delta);
        return "开启 · 最多 " + count + " 次 · 收敛阈值 " + limit;
    }
}
