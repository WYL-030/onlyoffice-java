package com.onlyoffice.editor.comparison;

import com.onlyoffice.word.comparison.ComparisonSearchWindow;
import com.onlyoffice.word.comparison.WordNumericDirection;
import com.onlyoffice.workbook.xml.SpreadsheetDefaultStyle;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.DataValidation;
import org.apache.poi.ss.usermodel.DataValidationHelper;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.CellRangeAddressList;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/** 按仅保留近期行的方式写入 Excel，保留原序号、文本类型和离线填写列。@author WangYunL */
final class ComparisonWorkbookWriter {
    private static final short ROW_WINDOW = 120;
    private static final int EXCEL_WIDTH_UNIT = 256;
    private static final int DOUBLE_WIDTH_FROM = 128;
    private static final int ROW_PADDING = 7;
    private static final int LINE_HEIGHT = 16;
    private static final float ROW_MAX_HEIGHT = 300f;
    private static final int ORIGINAL_COLUMN = 5;
    private static final int REVISED_COLUMN = 6;
    private static final String ID = "id";
    private static final String OPERATION = "operation";
    private static final String ADDED = "added";
    private static final String REMOVED = "removed";
    private static final String MODIFIED = "modified";
    private static final String ORIGINAL_NUMBERS = "originalNumbers";
    private static final String REVISED_NUMBERS = "revisedNumbers";
    private static final Pattern INVALID_XML = Pattern.compile("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F\\uFFFE\\uFFFF]");
    private static final Pattern LINE_BREAK = Pattern.compile("\\R");
    private static final DateTimeFormatter CHINA_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.of("Asia/Shanghai"));

    private ComparisonWorkbookWriter() {
    }

    /** 完整成品保存后再交付，结束时清理临时工作表。@author WangYunL */
    static void write(Path target, Data data) throws IOException {
        SXSSFWorkbook workbook = new SXSSFWorkbook(ROW_WINDOW);
        try (SXSSFWorkbook book = workbook; OutputStream output = Files.newOutputStream(target)) {
            book.setCompressTempFiles(true);
            Styles styles = new Styles(book);
            totals(book, styles, data);
            details(book, styles, data);
            book.setActiveSheet(1);
            book.setSelectedTab(1);
            SpreadsheetDefaultStyle.addToNewWorkbook(book.getXSSFWorkbook());
            book.write(output);
        } finally {
            workbook.dispose();
        }
    }

    private static void totals(Workbook book, Styles styles, Data data) {
        List<Object[]> rows = new ArrayList<>(16);
        rows.add(new Object[]{"原稿", data.originalName});
        rows.add(new Object[]{"新版", data.revisedName});
        rows.add(new Object[]{"导出时间（北京时间）", CHINA_TIME.format(Instant.now())});
        rows.add(new Object[]{"导出范围", data.options.selectedOnly ? "仅勾选的差异" : "当前筛选结果"});
        rows.add(new Object[]{"筛选条件", data.options.filters.isEmpty() ? "全部差异" : data.options.filters});
        rows.add(new Object[]{"完整比较条目", data.total});
        rows.add(new Object[]{"本次导出条目", data.entries.size()});
        rows.add(new Object[]{"新增", count(data, ADDED)});
        rows.add(new Object[]{"删除", count(data, REMOVED)});
        rows.add(new Object[]{"修改", count(data, MODIFIED)});
        if (data.options.includeReview) {
            long reviewed = data.entries.stream().filter(entry -> data.reviewed.contains(entry.change.get(ID))).count();
            rows.add(new Object[]{"导出时已核对", reviewed});
            rows.add(new Object[]{"导出时未核对", data.entries.size() - reviewed});
        }
        rows.add(new Object[]{"离线核对", "在「差异清单」使用筛选和离线结论下拉框，填写的结论和意见保存在本工作簿。"});
        List<Integer> widths = Arrays.asList(25, 70);
        Sheet sheet = header(book, "核对总览", styles, Arrays.asList("项目", "范围与数值"), widths, 0);
        for (int i = 0; i < rows.size(); i++) {
            writeRow(sheet.createRow(i + 1), styles, Arrays.asList(rows.get(i)), widths, false);
        }
    }

    private static long count(Data data, String operation) {
        return data.entries.stream().filter(entry -> operation.equals(entry.change.get(OPERATION))).count();
    }

    private static void details(Workbook book, Styles styles, Data data) {
        List<String> titles = new ArrayList<>(Arrays.asList(ComparisonWorkbookFormat.ORDINAL, "类型", "变更方式", "文档部位", "位置", "原稿摘要", "新版摘要"));
        List<Integer> widths = new ArrayList<>(Arrays.asList(11, 16, 14, 20, 35, 45, 45));
        if (data.options.includeReview) {
            titles.add("导出时核对状态");
            widths.add(21);
        }
        if (data.options.includeNotes) {
            titles.add("个人备注");
            widths.add(38);
        }
        if (!data.options.search.isMissingNode()) {
            titles.addAll(Arrays.asList("原稿命中片段", "新版命中片段"));
            widths.addAll(Arrays.asList(45, 45));
        }
        // 数字保留原稿中的文本形式，避免百分号或前导零被表格自动重解释。@author WangYunL
        boolean withNumbers = data.entries.stream().anyMatch(entry -> entry.change.containsKey(ORIGINAL_NUMBERS)
            || entry.change.containsKey(REVISED_NUMBERS));
        if (withNumbers) {
            titles.addAll(Arrays.asList("原稿数字", "新版数字", "数值变化", "变化量"));
            widths.addAll(Arrays.asList(24, 24, 16, 24));
        }
        int decisionColumn = titles.size();
        titles.addAll(Arrays.asList(ComparisonWorkbookFormat.DECISION, ComparisonWorkbookFormat.OPINION,
            ComparisonWorkbookFormat.CHANGE_ID, ComparisonWorkbookFormat.FINGERPRINT));
        widths.addAll(Arrays.asList(16, 40, 24, 76));
        Sheet sheet = header(book, ComparisonWorkbookFormat.DETAILS, styles, titles, widths, 1);
        // 隐藏的识别列也在排序范围内，确保普通列排序可带上校验依据。@author WangYunL
        sheet.setColumnHidden(titles.size() - 2, true);
        sheet.setColumnHidden(titles.size() - 1, true);
        int row = 1;
        for (Entry entry : data.entries) {
            writeRow(sheet.createRow(row++), styles, detailValues(data, entry, titles.size(), withNumbers), widths, true);
        }
        sheet.setAutoFilter(new CellRangeAddress(0, data.entries.size(), 0, titles.size() - 1));
        validateDecisions(sheet, data.entries.size(), decisionColumn);
    }

    private static List<Object> detailValues(Data data, Entry entry, int columns, boolean withNumbers) {
        Map<String, String> change = entry.change;
        String id = change.get(ID);
        List<Object> values = new ArrayList<>(columns);
        values.add(entry.ordinal);
        values.add(type(change.get("type")));
        values.add(operation(change.get(OPERATION)));
        values.add(scopes(change));
        values.add(change.get("label"));
        values.add(change.get("before"));
        values.add(change.get("after"));
        if (data.options.includeReview) {
            values.add(data.reviewed.contains(id) ? "已核对" : "未核对");
        }
        if (data.options.includeNotes) {
            values.add(data.notes.getOrDefault(id, java.util.Collections.emptyMap()).get("text"));
        }
        if (!data.options.search.isMissingNode()) {
            Map<String, ComparisonSearchWindow> hit = data.hits.get(id);
            values.add(hitText(hit.get("original")));
            values.add(hitText(hit.get("revised")));
        }
        if (withNumbers) {
            String before = change.get(ORIGINAL_NUMBERS);
            String after = change.get(REVISED_NUMBERS);
            values.add(before);
            values.add(after);
            values.add(before == null && after == null ? "" : WordNumericDirection.between(before, after).label);
            values.add(change.get("numberDelta"));
        }
        values.add("");
        values.add("");
        values.add(id);
        values.add(entry.fingerprint);
        return values;
    }

    private static Sheet header(Workbook book, String name, Styles styles, List<String> titles, List<Integer> widths, int fixedColumns) {
        Sheet sheet = book.createSheet(name);
        sheet.setDisplayGridlines(false);
        sheet.createFreezePane(fixedColumns, 1);
        Row row = sheet.createRow(0);
        row.setHeightInPoints(26);
        for (int i = 0; i < titles.size(); i++) {
            Cell title = row.createCell(i);
            title.setCellStyle(styles.header);
            title.setCellValue(titles.get(i));
            sheet.setColumnWidth(i, widths.get(i) * EXCEL_WIDTH_UNIT);
        }
        return sheet;
    }

    /** 表格中的来源文字只写为字符串，日期和文本中的引导字符均不会转成单元格公式。@author WangYunL */
    private static void writeRow(Row row, Styles styles, List<Object> values, List<Integer> widths, boolean details) {
        int height = LINE_HEIGHT + ROW_PADDING;
        for (int i = 0; i < values.size(); i++) {
            Cell cell = row.createCell(i);
            cell.setCellStyle(styles.forColumn(details, i));
            Object value = values.get(i);
            if (value instanceof Number) {
                cell.setCellValue(((Number) value).doubleValue());
            } else {
                String text = INVALID_XML.matcher(Objects.toString(value, "")).replaceAll("\uFFFD");
                cell.setCellValue(text);
                height = Math.max(height, estimatedHeight(text, widths.get(i)));
            }
        }
        row.setHeightInPoints(Math.min(height, ROW_MAX_HEIGHT));
    }

    private static int estimatedHeight(String text, int width) {
        int lines = 0;
        int usable = width - 3;
        for (String line : LINE_BREAK.split(text, -1)) {
            int length = line.codePoints().map(cp -> cp < DOUBLE_WIDTH_FROM ? 1 : 2).sum();
            lines += Math.max(1, (length + usable - 1) / usable);
        }
        return lines * LINE_HEIGHT + ROW_PADDING;
    }

    private static void validateDecisions(Sheet sheet, int rows, int column) {
        DataValidationHelper helper = sheet.getDataValidationHelper();
        DataValidation rule = helper.createValidation(helper.createExplicitListConstraint(new String[]{
            ComparisonWorkbookFormat.CONFIRMED, ComparisonWorkbookFormat.FOLLOW_UP, ComparisonWorkbookFormat.PENDING}),
            new CellRangeAddressList(1, rows, column, column));
        rule.setShowErrorBox(true);
        rule.setEmptyCellAllowed(true);
        rule.createErrorBox("请从下拉列表选择", "可选择已确认、需跟进或待补充。");
        sheet.addValidationData(rule);
    }

    private static String hitText(ComparisonSearchWindow hit) {
        return hit == null ? "" : hit.displayText();
    }

    private static String scopes(Map<String, String> change) {
        String original = scope(change.get("originalScope"));
        String revised = scope(change.get("revisedScope"));
        if (original.isEmpty()) {
            return revised.isEmpty() ? "未标明" : revised;
        }
        return revised.isEmpty() || original.equals(revised) ? original : original + "、" + revised;
    }

    private static String scope(String value) {
        switch (Objects.toString(value, "")) {
            case "body": return "正文";
            case "table": return "正文表格";
            case "header": return "页眉";
            case "footer": return "页脚";
            case "footnote": return "脚注";
            case "endnote": return "尾注";
            default: return "";
        }
    }

    private static String type(String value) {
        switch (Objects.toString(value, "")) {
            case "text": return "文字";
            case "image": return "图片";
            case "table": return "表格结构";
            case "format": return "格式";
            case "table-layout": return "表格版式";
            case "page-layout": return "页面设置";
            case "hyperlink": return "超链接";
            case "numbering": return "列表编号";
            case "comment": return "批注";
            case "paragraph-move": return "段落移动";
            // 离线 XLSX 核对表使用与网页一致的域代码类型。@author WangYunL
            case "field-code": return "域代码";
            // 控件核对表沿用现有筛选和导入绑定。@author WangYunL
            case "content-control": return "内容控件";
            default: return "未标明";
        }
    }

    private static String operation(String value) {
        switch (Objects.toString(value, "")) {
            case ADDED: return "新增";
            case REMOVED: return "删除";
            case MODIFIED: return "修改";
            default: return "未标明";
        }
    }

    /** 行保留服务端差异清单的真实序号。@author WangYunL */
    static final class Entry {
        final int ordinal;
        final Map<String, String> change;
        final String fingerprint;

        Entry(int ordinal, Map<String, String> change, String fingerprint) {
            this.ordinal = ordinal;
            this.change = change;
            this.fingerprint = fingerprint;
        }
    }

    /** 渲染只接收已准备好的数据，数据库及权限校验在导出服务完成。@author WangYunL */
    static final class Data {
        final String originalName;
        final String revisedName;
        final int total;
        final ComparisonWorkbookRequest options;
        final List<Entry> entries;
        final Set<String> reviewed;
        final Map<String, Map<String, String>> notes;
        final Map<String, Map<String, ComparisonSearchWindow>> hits;

        Data(String originalName, String revisedName, int total, ComparisonWorkbookRequest options, List<Entry> entries,
             Set<String> reviewed, Map<String, Map<String, String>> notes, Map<String, Map<String, ComparisonSearchWindow>> hits) {
            this.originalName = originalName;
            this.revisedName = revisedName;
            this.total = total;
            this.options = options;
            this.entries = entries;
            this.reviewed = reviewed;
            this.notes = notes;
            this.hits = hits;
        }
    }

    /** 每种颜色和格式由所有行共享，保持工作簿体积稳定。@author WangYunL */
    private static final class Styles {
        final CellStyle header;
        final CellStyle normal;
        final CellStyle original;
        final CellStyle revised;

        private Styles(Workbook book) {
            header = style(book, IndexedColors.WHITE, true);
            header.setFillForegroundColor(IndexedColors.DARK_BLUE.getIndex());
            header.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            normal = style(book, IndexedColors.BLACK, false);
            original = style(book, IndexedColors.DARK_RED, false);
            revised = style(book, IndexedColors.DARK_GREEN, false);
        }

        private CellStyle forColumn(boolean detail, int index) {
            if (detail && index == ORIGINAL_COLUMN) {
                return original;
            }
            return detail && index == REVISED_COLUMN ? revised : normal;
        }

        private static CellStyle style(Workbook book, IndexedColors color, boolean bold) {
            Font font = book.createFont();
            font.setFontName("Microsoft YaHei");
            font.setFontHeightInPoints((short) 11);
            font.setBold(bold);
            font.setColor(color.getIndex());
            CellStyle style = book.createCellStyle();
            style.setFont(font);
            style.setWrapText(true);
            style.setVerticalAlignment(VerticalAlignment.TOP);
            return style;
        }
    }
}
