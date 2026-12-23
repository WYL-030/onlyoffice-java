package com.onlyoffice.workbook.comparison;

import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** 标记包附带与两侧标记同范围的清单，公式与文本作为文字读取。@author WangYunL */
public final class WorkbookMarkManifest {
    private static final String[] HEADER = {"原表文件", "新版文件", "原工作表", "新版工作表", "编号", "字段", "原位置", "新版位置",
        "差异类型", "原值类型", "原值", "原显示值", "原公式", "原数字格式", "新版值类型", "新版值", "新版显示值", "新版公式", "新版数字格式"};

    private WorkbookMarkManifest() {
    }

    static void write(OutputStream output, WorkbookComparisonResult result, List<WorkbookComparisonResult.Change> changes)
        throws IOException {
        Writer writer = new OutputStreamWriter(output, StandardCharsets.UTF_8);
        writer.write('\ufeff');
        line(writer, HEADER);
        for (WorkbookComparisonResult.Change change : changes) {
            line(writer, fields(result, change));
        }
        writer.flush();
    }

    /** 两种导出共用列定义和原始字段，CSV 转义只在写出 CSV 时应用。@author WangYunL */
    public static String[] header() {
        return HEADER.clone();
    }

    public static String[] fields(WorkbookComparisonResult result, WorkbookComparisonResult.Change change) {
        WorkbookComparisonResult.SheetPair pair = result.sheets.get(change.sheetId);
        WorkbookComparisonResult.RecordLocation record = change.record;
        boolean ownSheets = change.range != null && change.range.hasOwnSheets();
        return new String[] {result.originalName, result.revisedName,
            ownSheets ? change.range.originalSheet : pair.originalName,
            ownSheets ? change.range.revisedSheet : pair.revisedName,
            record == null ? null : record.key, ownSheets ? change.address : record == null ? null : record.field,
            address(change, true), address(change, false), label(change),
            type(change.before), value(change.before), display(change.before), formula(change.before), numberFormat(change.before),
            type(change.after), value(change.after), display(change.after), formula(change.after), numberFormat(change.after)};
    }

    /** 导出时保留移动前后的规则范围，模板内真实位置分别留在两侧。@author WangYunL */
    private static String address(WorkbookComparisonResult.Change change, boolean original) {
        if (change.record != null) {
            return original ? change.record.originalAddress : change.record.revisedAddress;
        }
        if (change.range != null) {
            return original ? change.range.originalAddress : change.range.revisedAddress;
        }
        return (original ? change.before : change.after) == null ? null : change.address;
    }

    private static String value(WorkbookComparisonCell cell) {
        return cell == null ? null : cell.value;
    }

    private static String type(WorkbookComparisonCell cell) {
        if (cell == null) {
            return null;
        }
        switch (cell.type) {
            case "text": return "文本";
            case "number": return "数值";
            case "boolean": return "布尔值";
            case "error": return "错误值";
            case "uncached": return "未保存结果";
            case WorkbookCellAppearance.KIND: return "外观";
            default: return "结构";
        }
    }

    private static String display(WorkbookComparisonCell cell) {
        return cell == null ? null : cell.display;
    }

    private static String formula(WorkbookComparisonCell cell) {
        return cell == null ? null : cell.formula;
    }

    private static String numberFormat(WorkbookComparisonCell cell) {
        return cell == null ? null : cell.numberFormat;
    }

    private static String label(WorkbookComparisonResult.Change change) {
        if (change.label != null) {
            return change.label;
        }
        switch (change.kind) {
            case "added": return "新增单元格";
            case "removed": return "删除单元格";
            case "value": return "值或数据类型";
            case "formula": return "公式";
            case "cached": return "公式保存结果";
            case "format": return "数字格式";
            // 标记稿与在线明细使用同一类日期显示差异说明。@author WangYunL
            case WorkbookComparisonCell.DATE_SYSTEM: return "日期基准影响";
            case "record-added": return "新增记录";
            case "record-removed": return "删除记录";
            default: return "工作表结构";
        }
    }

    /** 工作簿核对类 CSV 共用单元格转义规则。@author WangYunL */
    public static void line(Writer output, String... fields) throws IOException {
        for (int index = 0; index < fields.length; index++) {
            if (index > 0) {
                output.write(',');
            }
            output.write('"');
            String text = fields[index];
            if (text != null) {
                if (possiblyFormula(text)) {
                    output.write('\'');
                }
                output.write(text.replace("\"", "\"\""));
            }
            output.write('"');
        }
        output.write("\r\n");
    }

    private static boolean possiblyFormula(String text) {
        for (int index = 0; index < text.length(); index++) {
            char next = text.charAt(index);
            if (!Character.isWhitespace(next) && !Character.isSpaceChar(next) && next != '\ufeff') {
                return next == '=' || next == '+' || next == '-' || next == '@';
            }
        }
        return false;
    }
}
