package com.onlyoffice.workbook.copy;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.workbook.comparison.WorkbookComparisonSource;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFRichTextString;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTCell;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTRow;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTWorksheet;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.STCellType;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 检查指定矩形内的文本空格。生成副本时从原快照复核每个勾选位置及其新值。
 *
 * @author WangYunL
 * @since 2026-12-20
 */
public final class WorkbookTrimSpaces {
    private static final String OPERATION = "清理空格副本";
    private static final int MAX_CHARACTERS = 2000000;
    private final WorkbookTrimRequest options;
    private final Report report;
    private int characters;

    /**
     * 确认源工作簿及目标选区可以编辑，并生成只读候选清单。
     *
     * @param workbook 已冻结的源工作簿
     * @param request 清理请求
     * @author WangYunL
     * @since 2026-12-20
     */
    private WorkbookTrimSpaces(XSSFWorkbook workbook, JsonNode request) {
        WorkbookWorksheetCopies.requireUnsigned(workbook, OPERATION);
        options = new WorkbookTrimRequest(workbook, request);
        report = new Report(options.sheet.getSheetName(), options.range.formatAsString());
        scan();
    }

    /**
     * 返回清理前后文字和跳过的单元格分类数量。
     *
     * @param workbook 已核对版本的源工作簿
     * @param request 清理选项
     * @return 本次检查的只读预览
     * @author WangYunL
     * @since 2026-12-20
     */
    public static Report preview(XSSFWorkbook workbook, JsonNode request) {
        return new WorkbookTrimSpaces(workbook, request).report;
    }

    /**
     * 从原工作簿重新生成候选值，只有全部请求地址均在候选内才产出独立副本。
     *
     * @param source 已授权且版本一致的文件快照
     * @param request 清理范围、方式及选中的地址
     * @param output 独立副本临时路径
     * @return 完整下载名称
     * @throws IOException 读取原稿或生成副本失败
     * @author WangYunL
     * @since 2026-12-20
     */
    public static String write(WorkbookComparisonSource source, JsonNode request, Path output) throws IOException {
        Set<String> selected = WorkbookTrimRequest.selected(request);
        WorkbookTrimSpaces plan = new WorkbookTrimSpaces(source.workbook, request);
        Map<String, String> replacements = new HashMap<>(selected.size());
        for (Change change : plan.report.changes) {
            if (selected.contains(change.address)) {
                replacements.put(change.address, change.after);
            }
        }
        if (replacements.size() != selected.size()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "勾选位置不在本次可清理清单中，请重新预览");
        }
        XSSFSheet sheet = plan.options.sheet;
        Map<String, XSSFSheet> parts = new HashMap<>(1);
        parts.put(WorkbookWorksheetCopies.partName(sheet), sheet);
        WorkbookWorksheetCopies.write(source.snapshot, output, parts, OPERATION, (original, copy) -> apply(copy, replacements),
            WorkbookInputProtection.recalculate(source.workbook));
        return source.name.substring(0, source.name.lastIndexOf('.')) + "-" + OPERATION + ".xlsx";
    }

    /**
     * 按工作表实际顺序检查已存位置，首行表头和范围外内容不计入结果。
     *
     * @author WangYunL
     * @since 2026-12-20
     */
    private void scan() {
        WorkbookInputProtection formulas = new WorkbookInputProtection(options.range, WorkbookInputProtection.formulaRanges(options.sheet));
        int first = options.range.getFirstRow() + (options.header ? 1 : 0);
        for (int index = first; index <= options.range.getLastRow(); index++) {
            Row row = options.sheet.getRow(index);
            if (row == null) {
                continue;
            }
            for (Cell cell : row) {
                if (options.range.isInRange(index, cell.getColumnIndex())) {
                    inspect((XSSFCell) cell, formulas);
                }
            }
        }
    }

    /**
     * 先保护公式和特殊位置，再提取普通文字。数字、日期、布尔与错误值不转换为字符串。
     *
     * @param cell 已存单元格
     * @param formulas 公式结果保护范围
     * @author WangYunL
     * @since 2026-12-20
     */
    private void inspect(XSSFCell cell, WorkbookInputProtection formulas) {
        if (formulas.isFormula(cell)) {
            report.formulas++;
            return;
        }
        if (!WorkbookTrimText.ordinary(cell)) {
            report.unsupported++;
            return;
        }
        STCellType.Enum type = cell.getCTCell().getT();
        boolean text = type == STCellType.INLINE_STR || type == STCellType.S || type == STCellType.STR;
        if (!text) {
            return;
        }
        String value = WorkbookTrimText.read(cell);
        if (value == null) {
            report.unsupported++;
        } else if (WorkbookTrimText.blank(value)) {
            report.blank++;
        } else {
            record(cell.getCTCell().getR(), value);
        }
    }

    /**
     * 对有变化的文字限制总量，超限时禁止只返回部分候选。
     *
     * @param address 当前单元格地址
     * @param before 清理前的原文
     * @author WangYunL
     * @since 2026-12-20
     */
    private void record(String address, String before) {
        report.checked++;
        String after = WorkbookTrimText.clean(before, options);
        if (before.equals(after)) {
            return;
        }
        characters += before.length() + after.length();
        if (report.changes.size() >= WorkbookTrimRequest.MAX_CHANGES || characters > MAX_CHARACTERS) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "清理预览最多 5000 处，前后文字合计不超过 200 万字符，请缩小范围");
        }
        report.changes.add(new Change(address, before, after));
    }

    /**
     * 将选中的文本写为独立内联字符串，保持源共享表、其他引用、单元格样式和公式不变。
     *
     * @param copy 独立复制的工作表 XML
     * @param values 基于同一快照计算的地址与清理后内容
     * @author WangYunL
     * @since 2026-12-20
     */
    private static void apply(CTWorksheet copy, Map<String, String> values) {
        Set<String> written = new HashSet<>(values.size());
        for (CTRow row : copy.getSheetData().getRowList()) {
            for (CTCell cell : row.getCList()) {
                String value = values.get(cell.getR());
                if (value == null) {
                    continue;
                }
                if (!written.add(cell.getR()) || cell.isSetF()) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "原稿单元格地址不唯一或已包含公式");
                }
                if (cell.isSetV()) {
                    cell.unsetV();
                }
                cell.setT(STCellType.INLINE_STR);
                cell.setIs(new XSSFRichTextString(value).getCTRst());
            }
        }
        if (written.size() != values.size()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "未能确认所有勾选位置，请检查原工作表");
        }
    }

    /** 本次扫描的普通非空文本数、排除项和待确认的变化。@author WangYunL @since 2026-12-20 */
    public static final class Report {
        public final String sheet;
        public final String range;
        public final List<Change> changes = new ArrayList<>();
        public int checked;
        public int formulas;
        public int unsupported;
        public int blank;

        /**
         * 保存源表和规范化范围。
         *
         * @param sheet 工作表原名
         * @param range A1 格式的选区
         * @author WangYunL
         * @since 2026-12-20
         */
        private Report(String sheet, String range) {
            this.sheet = sheet;
            this.range = range;
        }
    }

    /** 可勾选的原始文字和清理结果。@author WangYunL @since 2026-12-20 */
    static final class Change {
        public final String address;
        public final String before;
        public final String after;

        /**
         * 保存同一个源位置的新旧文字。
         *
         * @param address 规范化原始地址
         * @param before 原始文字
         * @param after 清理结果
         * @author WangYunL
         * @since 2026-12-20
         */
        private Change(String address, String before, String after) {
            this.address = address;
            this.before = before;
            this.after = after;
        }
    }
}
