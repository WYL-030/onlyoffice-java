package com.onlyoffice.workbook.comparison;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 只对不同名的表推荐两侧均唯一的相同表头，不返回任何表头内容。@author WangYunL */
final class WorkbookSheetPairSuggestions {
    private static final int MAX_ROWS = 12;
    private static final int MAX_COLUMNS = 256;
    private static final int MAX_HEADER_LENGTH = 160;

    private WorkbookSheetPairSuggestions() {
    }

    static List<Map<String, String>> find(XSSFWorkbook original, XSSFWorkbook revised) {
        Map<List<String>, List<String>> left = headers(original, revised);
        Map<List<String>, List<String>> right = headers(revised, original);
        List<Map<String, String>> result = new ArrayList<>();
        left.forEach((key, names) -> {
            List<String> others = right.get(key);
            boolean uniqueRevised = others != null && others.size() == 1;
            if (names.size() == 1 && uniqueRevised) {
                Map<String, String> pair = new LinkedHashMap<>(4);
                pair.put("original", names.get(0));
                pair.put("revised", others.get(0));
                result.add(pair);
            }
        });
        return result;
    }

    private static Map<List<String>, List<String>> headers(XSSFWorkbook book, XSSFWorkbook other) {
        Map<List<String>, List<String>> groups = new LinkedHashMap<>();
        for (int i = 0; i < book.getNumberOfSheets(); i++) {
            XSSFSheet sheet = book.getSheetAt(i);
            String name = sheet.getSheetName();
            if (other.getSheet(name) == null) {
                List<String> header = header(sheet);
                if (!header.isEmpty()) {
                    groups.computeIfAbsent(header, key -> new ArrayList<>()).add(name);
                }
            }
        }
        return groups;
    }

    private static List<String> header(XSSFSheet sheet) {
        for (int index = 0; index < MAX_ROWS; index++) {
            Row row = sheet.getRow(index);
            if (row == null) {
                continue;
            }
            List<String> labels = labels(row);
            if (labels.size() > 1) {
                return labels;
            }
        }
        return Collections.emptyList();
    }

    private static List<String> labels(Row row) {
        List<String> labels = new ArrayList<>();
        for (Cell cell : row) {
            if (cell.getCellType() == CellType.BLANK) {
                continue;
            }
            if (cell.getCellType() != CellType.STRING || cell.getColumnIndex() >= MAX_COLUMNS) {
                return Collections.emptyList();
            }
            String text = cell.getStringCellValue().trim();
            if (text.length() > MAX_HEADER_LENGTH) {
                return Collections.emptyList();
            }
            if (!text.isEmpty()) {
                labels.add(cell.getColumnIndex() + ":" + text.toLowerCase(Locale.ROOT));
            }
        }
        return labels;
    }
}
