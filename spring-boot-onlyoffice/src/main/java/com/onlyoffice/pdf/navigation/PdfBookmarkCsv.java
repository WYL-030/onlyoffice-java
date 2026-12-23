package com.onlyoffice.pdf.navigation;

import com.onlyoffice.document.csv.CsvExcelImportSource;
import com.onlyoffice.pdf.page.PdfPagePlan;

import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 将目录 CSV 的父节点关系转换为可编辑的内部书签。@author WangYunL */
final class PdfBookmarkCsv {
    private static final int MAX_BYTES = 256 * 1024;

    private PdfBookmarkCsv() {
    }

    static Result read(MultipartFile file, int pageCount) throws IOException {
        if (file.getSize() > MAX_BYTES || pageCount < 1) {
            throw PdfPagePlan.invalid("目录 CSV 须在 256 KiB 以内，目标 PDF 须含有效页面");
        }
        List<List<String>> rows = CsvExcelImportSource.read(file, "UTF-8", "comma").rows;
        List<String> headings = rows.get(0);
        int idColumn = requiredColumn(headings, "序号");
        int parentColumn = requiredColumn(headings, "父章节序号");
        int titleColumn = requiredColumn(headings, "标题");
        int pageColumn = requiredColumn(headings, "物理页码");
        List<Bookmark> bookmarks = new ArrayList<>();
        Deque<Ancestor> ancestors = new ArrayDeque<>();
        Set<Integer> ids = new HashSet<>();
        int skipped = 0;
        for (int index = 1; index < rows.size(); index++) {
            List<String> row = rows.get(index);
            int number = index + 1;
            int id = positive(cell(row, idColumn), number);
            String parentText = cell(row, parentColumn);
            int parent = parentText.isEmpty() ? 0 : positive(parentText, number);
            if (!ids.add(id)) {
                throw invalidRow(number, "序号重复");
            }
            while (!ancestors.isEmpty() && ancestors.peek().id != parent) {
                ancestors.pop();
            }
            if (parent != 0 && ancestors.isEmpty()) {
                throw invalidRow(number, "父章节不在当前分支，请保留原目录顺序");
            }
            int level = ancestors.isEmpty() ? 0 : ancestors.peek().level;
            String pageText = cell(row, pageColumn);
            if (pageText.isEmpty()) {
                skipped++;
            } else {
                int page = positive(pageText, number);
                String title = cell(row, titleColumn);
                if (page > pageCount || title.isEmpty() || title.length() > PdfBookmarkPlan.MAX_TITLE_LENGTH
                        || title.codePoints().anyMatch(Character::isISOControl)) {
                    throw invalidRow(number, "标题或目标页码超出允许范围");
                }
                if (bookmarks.size() >= PdfBookmarkPlan.MAX_BOOKMARKS) {
                    throw PdfPagePlan.invalid("目录最多载入 160 条内部书签");
                }
                level = Math.min(PdfBookmarkPlan.MAX_LEVEL, level + 1);
                bookmarks.add(new Bookmark(title, page, level));
            }
            ancestors.push(new Ancestor(id, level));
        }
        if (bookmarks.isEmpty()) {
            throw PdfPagePlan.invalid("目录 CSV 没有可定位的内部书签");
        }
        return new Result(bookmarks, skipped);
    }

    private static int requiredColumn(List<String> headings, String name) {
        int index = headings.indexOf(name);
        if (index < 0 || index != headings.lastIndexOf(name)) {
            throw PdfPagePlan.invalid("目录 CSV 须包含唯一的「" + name + "」列");
        }
        return index;
    }

    private static String cell(List<String> row, int column) {
        return column < row.size() ? row.get(column).trim() : "";
    }

    private static int positive(String value, int number) {
        try {
            int parsed = Integer.parseInt(value);
            if (parsed > 0) {
                return parsed;
            }
        } catch (NumberFormatException failure) {
            throw invalidRow(number, "序号、父章节序号或页码须为正整数");
        }
        throw invalidRow(number, "序号、父章节序号或页码须为正整数");
    }

    private static RuntimeException invalidRow(int row, String reason) {
        return PdfPagePlan.invalid("CSV 第 " + row + " 条记录：" + reason);
    }

    /** 保存经过父级核对后的当前分支节点。@author WangYunL */
    private static final class Ancestor {
        final int id;
        final int level;

        Ancestor(int id, int level) {
            this.id = id;
            this.level = level;
        }
    }

    /** 只返回内部定位需要的标题、页码和层级。@author WangYunL */
    static final class Bookmark {
        public final String title;
        public final int page;
        public final int level;

        Bookmark(String title, int page, int level) {
            this.title = title;
            this.page = page;
            this.level = level;
        }
    }

    /** 包含转成可编辑条目的书签及被跳过的分组数量。@author WangYunL */
    static final class Result {
        public final List<Bookmark> bookmarks;
        public final int skipped;

        Result(List<Bookmark> bookmarks, int skipped) {
            this.bookmarks = bookmarks;
            this.skipped = skipped;
        }
    }
}
