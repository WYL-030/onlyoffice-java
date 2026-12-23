package com.onlyoffice.workbook.inspection;

import com.onlyoffice.workbook.comparison.WorkbookComparison;
import com.onlyoffice.workbook.inspection.validation.WorkbookValidationInventory;
import com.onlyoffice.workbook.xml.WorkbookRuleXml;

import org.apache.poi.ss.usermodel.SheetVisibility;
import org.apache.poi.ss.util.CellAddress;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 在同一个保存版本中列出传统备注及现代线程批注。@author WangYunL */
final class WorkbookCommentInventory {
    private static final int MAX_COMMENTS = 2000;
    private static final int MAX_EXCERPT = 1600;
    private static final int MAX_AUTHOR = 180;
    private static final int MAX_DETAIL = 65_536;
    private static final int MAX_QUERY = 200;
    private static final int MATCH_CONTEXT = 220;

    private WorkbookCommentInventory() {
    }

    static Report inspect(XSSFWorkbook book, String revision) throws IOException {
        return inspect(book, revision, null);
    }

    /** 查找已保存的全文，先判断命中再执行清单上限和节选。@author WangYunL */
    static Report search(XSSFWorkbook book, String revision, String supplied) throws IOException {
        String query = supplied.trim();
        if (query.isEmpty() || query.length() > MAX_QUERY) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请输入 1 至 200 个字符的批注搜索词");
        }
        return inspect(book, revision, Pattern.compile(query, Pattern.LITERAL | Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE));
    }

    private static Report inspect(XSSFWorkbook book, String revision, Pattern query) throws IOException {
        WorkbookComparison.checkWorkbook(book);
        WorkbookCellCommentReader reader = new WorkbookCellCommentReader(book);
        Report report = new Report(revision);
        for (int index = 0; index < book.getNumberOfSheets(); index++) {
            report.sheets.add(book.getSheetName(index));
        }
        for (int index = 0; index < book.getNumberOfSheets(); index++) {
            String sheet = book.getSheetName(index);
            SheetVisibility visibility = book.getSheetVisibility(index);
            for (Map.Entry<CellAddress, WorkbookCellComments.Group> cell : reader.read(book.getSheetAt(index)).cells.entrySet()) {
                String address = cell.getKey().formatAsString();
                WorkbookCellComments.Group group = cell.getValue();
                if (!append(report, sheet, visibility, address, group.notes, 0, query)
                    || !append(report, sheet, visibility, address, group.discussions, group.notes.size(), query)) {
                    report.truncated = true;
                    return report;
                }
            }
        }
        return report;
    }

    /** 序号仅在同一单元格和同一保存快照内有效，备注排在讨论之前。@author WangYunL */
    static Detail detail(XSSFWorkbook book, String sheet, String address, int number) throws IOException {
        WorkbookComparison.checkWorkbook(book);
        int sheetIndex = WorkbookRuleXml.requireSheet(book, sheet);
        CellReference cell = WorkbookRuleXml.requireCell(address);
        CellAddress key = new CellAddress(cell.getRow(), cell.getCol());
        WorkbookCellComments.Group group = new WorkbookCellCommentReader(book).read(book.getSheetAt(sheetIndex)).cells.get(key);
        return new Detail(find(group, number));
    }

    /** 详情与导出使用同一套单元格内的批注次序。@author WangYunL */
    static WorkbookCellComments.Entry find(WorkbookCellComments.Group group, int number) {
        if (number < 1 || group == null || number > group.notes.size() + group.discussions.size()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "此单元格不存在对应的已保存批注");
        }
        int index = number - 1;
        return index < group.notes.size() ? group.notes.get(index)
            : group.discussions.get(index - group.notes.size());
    }

    private static boolean append(Report report, String sheet, SheetVisibility visibility, String address,
                                  List<WorkbookCellComments.Entry> source, int offset, Pattern query) {
        for (int index = 0; index < source.size(); index++) {
            WorkbookCellComments.Entry comment = source.get(index);
            int found = match(query, address, comment);
            if (found == Integer.MIN_VALUE) {
                continue;
            }
            if (report.entries.size() == MAX_COMMENTS) {
                return false;
            }
            report.entries.add(new Entry(sheet, visibility, address, comment, offset + index + 1, found));
        }
        return true;
    }

    private static int match(Pattern query, String address, WorkbookCellComments.Entry comment) {
        if (query == null) {
            return -1;
        }
        Matcher matcher = query.matcher(comment.text);
        if (matcher.find()) {
            return matcher.start();
        }
        return query.matcher(address).find() || query.matcher(comment.activity.author).find() ? -1 : Integer.MIN_VALUE;
    }

    /** 命中在节选之外时，保留命中附近的上下文。@author WangYunL */
    private static String snippet(String value, int match) {
        if (match < MAX_EXCERPT - MAX_QUERY) {
            return WorkbookValidationInventory.excerpt(value, MAX_EXCERPT);
        }
        int start = Math.max(0, match - MATCH_CONTEXT);
        if (Character.isLowSurrogate(value.charAt(start))) {
            start--;
        }
        int end = Math.min(value.length(), start + MAX_EXCERPT - 2);
        if (end < value.length() && Character.isHighSurrogate(value.charAt(end - 1))) {
            end--;
        }
        return "…" + value.substring(start, end) + (end < value.length() ? "…" : "");
    }

    /** 普通备注无解决状态，线程保存独立的解决标记。@author WangYunL */
    static final class Entry {
        public final String sheet;
        public final String visibility;
        public final String range;
        public final String anchor;
        public final String type;
        public final String settings;
        public final boolean locatable;
        public final Boolean resolved;
        public final String author;
        public final String lastActivity;
        public final Integer replies;
        public final int number;
        public final boolean clipped;

        Entry(String sheet, SheetVisibility visibility, String address, WorkbookCellComments.Entry comment, int number, int match) {
            this.sheet = sheet;
            this.visibility = visibility.name();
            range = address;
            anchor = address;
            resolved = comment.resolved;
            author = WorkbookValidationInventory.excerpt(comment.activity.author, MAX_AUTHOR);
            lastActivity = comment.activity.latest;
            replies = comment.activity.replies;
            type = resolved == null ? "备注" : "讨论批注";
            settings = snippet(comment.text, match);
            locatable = visibility == SheetVisibility.VISIBLE;
            this.number = number;
            clipped = comment.text.length() > MAX_EXCERPT;
        }
    }

    /** 详情上限独立于清单节选，超限时提示仍可到源文件查看。@author WangYunL */
    static final class Detail {
        public final String text;
        public final boolean clipped;

        Detail(WorkbookCellComments.Entry entry) {
            text = WorkbookValidationInventory.excerpt(entry.text, MAX_DETAIL);
            clipped = entry.text.length() > MAX_DETAIL;
        }
    }

    /** 清单范围和实际定位使用同一个工作簿版本。@author WangYunL */
    static final class Report {
        public final String revision;
        public final List<String> sheets = new ArrayList<>();
        public final List<Entry> entries = new ArrayList<>();
        public boolean truncated;

        Report(String revision) {
            this.revision = revision;
        }
    }
}
