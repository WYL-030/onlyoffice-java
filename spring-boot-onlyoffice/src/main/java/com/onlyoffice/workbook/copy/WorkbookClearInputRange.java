package com.onlyoffice.workbook.copy;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.workbook.comparison.WorkbookComparisonSource;
import com.onlyoffice.workbook.inspection.WorkbookColumnCheckRange;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFChartSheet;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTCell;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTRow;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTWorksheet;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 清除录入范围中的常量，保留表格结构、样式和公式。@author WangYunL */
public final class WorkbookClearInputRange {
    private static final String OPERATION = "录入区清空副本";
    private static final int MAX_CELLS = 100000;
    private static final int MAX_RANGES = 20;
    private static final int MAX_EXAMPLES = 12;
    private static final String SHEET_FIELD = "sheet";
    private static final String RANGE_FIELD = "range";
    private final XSSFSheet sheet;
    private final CellRangeAddress range;
    private final int width;
    private final Set<String> targets = new LinkedHashSet<>();
    private final Report report;

    private WorkbookClearInputRange(XSSFWorkbook workbook, JsonNode request) {
        JsonNode sheetNumber = request.path(SHEET_FIELD);
        if (!sheetNumber.isIntegralNumber() || !sheetNumber.canConvertToInt()) {
            throw invalid("请选择普通工作表");
        }
        int index = sheetNumber.intValue();
        if (index < 0 || index >= workbook.getNumberOfSheets()) {
            throw invalid("工作表编号超出原稿范围");
        }
        sheet = workbook.getSheetAt(index);
        if (sheet instanceof XSSFChartSheet || sheet.getProtect()) {
            throw invalid("请选择未受工作表保护的普通工作表");
        }
        range = WorkbookColumnCheckRange.range(request.path(RANGE_FIELD).asText(""));
        width = range.getLastColumn() - range.getFirstColumn() + 1;
        if (area() > MAX_CELLS) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "录入范围最多支持 100000 个单元格");
        }
        report = new Report(sheet.getSheetName(), range.formatAsString());
    }

    /**
     * 在清空前按共用保护范围预览常量与不可修改位置。
     *
     * @param workbook 源工作簿
     * @param request 选区参数
     * @return 原清空预览的统计与坐标
     * @author WangYunL
     * @since 2026-12-20
     */
    public static Report preview(XSSFWorkbook workbook, JsonNode request) {
        WorkbookWorksheetCopies.requireUnsigned(workbook, OPERATION);
        WorkbookClearInputRange plan = new WorkbookClearInputRange(workbook, request);
        plan.collect(WorkbookInputProtection.formulaRanges(plan.sheet));
        return plan.report;
    }

    /**
     * 保留原清空规则，按工作表复用公式范围并在独立副本标记重算。
     *
     * @param source 受控的工作簿快照
     * @param request 单区或多区清空参数
     * @param output 副本输出路径
     * @return 下载文件名
     * @throws IOException 写出副本失败
     * @author WangYunL
     * @since 2026-12-20
     */
    public static String write(WorkbookComparisonSource source, JsonNode request, Path output) throws IOException {
        WorkbookWorksheetCopies.requireUnsigned(source.workbook, OPERATION);
        List<WorkbookClearInputRange> plans = selection(source.workbook, request);
        Map<String, XSSFSheet> selected = new HashMap<>(plans.size());
        Map<XSSFSheet, List<CellRangeAddress>> protectedAreas = new HashMap<>(plans.size());
        Map<XSSFSheet, Set<String>> cells = new HashMap<>(plans.size());
        for (WorkbookClearInputRange plan : plans) {
            List<CellRangeAddress> formulas = protectedAreas.get(plan.sheet);
            if (formulas == null) {
                formulas = WorkbookInputProtection.formulaRanges(plan.sheet);
                protectedAreas.put(plan.sheet, formulas);
            }
            plan.collect(formulas);
            if (plan.targets.isEmpty()) {
                throw invalid("所选范围没有可清除的常量：" + plan.report.sheet + " · " + plan.report.range);
            }
            selected.put(WorkbookWorksheetCopies.partName(plan.sheet), plan.sheet);
            cells.computeIfAbsent(plan.sheet, ignored -> new LinkedHashSet<>()).addAll(plan.targets);
        }
        WorkbookWorksheetCopies.write(source.snapshot, output, selected, OPERATION, (sheet, copy) -> clear(copy, cells.get(sheet)),
            WorkbookInputProtection.recalculate(source.workbook));
        return source.name.substring(0, source.name.lastIndexOf('.')) + "-" + OPERATION + ".xlsx";
    }

    /** 批次合并同一工作表的命中位置，范围重叠时先请用户核对。@author WangYunL */
    private static List<WorkbookClearInputRange> selection(XSSFWorkbook workbook, JsonNode request) {
        JsonNode ranges = request.path("ranges");
        if (ranges.isMissingNode()) {
            return Collections.singletonList(new WorkbookClearInputRange(workbook, request));
        }
        boolean validCount = ranges.isArray() && !ranges.isEmpty() && ranges.size() <= MAX_RANGES;
        if (!validCount || request.has(SHEET_FIELD) || request.has(RANGE_FIELD)) {
            throw invalid("批量清空每次请选择 1 至 20 个范围");
        }
        List<WorkbookClearInputRange> plans = new ArrayList<>(ranges.size());
        long total = 0;
        for (JsonNode item : ranges) {
            WorkbookClearInputRange next = new WorkbookClearInputRange(workbook, item);
            if (plans.stream().anyMatch(previous -> previous.sheet == next.sheet && previous.range.intersects(next.range))) {
                throw invalid("同一工作表的录入范围不能重叠");
            }
            total += next.area();
            if (total > MAX_CELLS) {
                throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "批量录入范围合计最多支持 100000 个单元格");
            }
            plans.add(next);
        }
        return plans;
    }

    private long area() {
        return (long) (range.getLastRow() - range.getFirstRow() + 1) * width;
    }

    /**
     * 只收集选区内的常量，保留由其他位置公式定义的结果格。
     *
     * @param formulas 本工作表显式公式范围
     * @author WangYunL
     * @since 2026-12-20
     */
    private void collect(List<CellRangeAddress> formulas) {
        WorkbookInputProtection protectedCells = new WorkbookInputProtection(range, formulas);
        for (int row = range.getFirstRow(); row <= range.getLastRow(); row++) {
            Row current = sheet.getRow(row);
            if (current == null) {
                continue;
            }
            for (Cell cell : current) {
                if (range.isInRange(row, cell.getColumnIndex())) {
                    classify((XSSFCell) cell, protectedCells);
                }
            }
        }
    }

    /**
     * 按公式、元数据或普通常量分类。
     *
     * @param cell 选区内单元格
     * @param formulas 当前选区的公式保护信息
     * @author WangYunL
     * @since 2026-12-20
     */
    private void classify(XSSFCell cell, WorkbookInputProtection formulas) {
        CTCell stored = cell.getCTCell();
        if (formulas.isFormula(cell)) {
            report.formulas++;
        } else if (stored.isSetCm() || stored.isSetVm() || !stored.isSetR()) {
            report.unsupported++;
        } else if (stored.isSetV() || stored.isSetIs()) {
            targets.add(stored.getR());
            report.clearable++;
            if (report.examples.size() < MAX_EXAMPLES) {
                report.examples.add(cell.getAddress().formatAsString());
            }
        }
    }

    private static void clear(CTWorksheet copy, Set<String> targets) {
        for (CTRow row : copy.getSheetData().getRowList()) {
            for (CTCell cell : row.getCList()) {
                if (targets.contains(cell.getR())) {
                    if (cell.isSetV()) {
                        cell.unsetV();
                    }
                    if (cell.isSetIs()) {
                        cell.unsetIs();
                    }
                    if (cell.isSetT()) {
                        cell.unsetT();
                    }
                }
            }
        }
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    /** 预览公开坐标和数量，不返回历史录入值。@author WangYunL */
    public static final class Report {
        public final String sheet;
        public final String range;
        public final List<String> examples = new ArrayList<>(MAX_EXAMPLES);
        public int clearable;
        public int formulas;
        public int unsupported;

        private Report(String sheet, String range) {
            this.sheet = sheet;
            this.range = range;
        }
    }
}
