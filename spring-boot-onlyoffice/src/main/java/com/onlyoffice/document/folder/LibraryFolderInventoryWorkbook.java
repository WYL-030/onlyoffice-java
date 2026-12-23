package com.onlyoffice.document.folder;

import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.workbook.xml.SpreadsheetDefaultStyle;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/** 将目录统计及原文件元数据写为两个工作表，名称和路径始终使用文本单元格。@author WangYunL */
final class LibraryFolderInventoryWorkbook {
    private static final ZoneId DISPLAY_TIME = ZoneId.of("Asia/Shanghai");
    private static final int WIDTH_UNIT = 256;

    private LibraryFolderInventoryWorkbook() {
    }

    static byte[] write(LibraryFolderScope scope, List<LocalDocumentStore.Document> files) throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            Formats formats = new Formats(workbook);
            writeDirectories(workbook, scope, files, formats);
            writeFiles(workbook, scope, files, formats);
            SpreadsheetDefaultStyle.addToNewWorkbook(workbook);
            workbook.write(output);
            return output.toByteArray();
        }
    }

    private static void writeDirectories(XSSFWorkbook workbook, LibraryFolderScope scope, List<LocalDocumentStore.Document> files,
                                         Formats formats) {
        String[] headers = {"文件夹路径", "直属子文件夹数", "直属文件数", "直属文件大小（字节）"};
        Sheet sheet = sheet(workbook, "目录清单", formats.header, headers, 66, 18, 16, 26);
        Map<String, List<LocalDocumentStore.Document>> byFolder = files.stream()
            .collect(Collectors.groupingBy(file -> scope.folderFor(file.getId())));
        List<LibraryFolderStore.Folder> directories = scope.directories();
        Map<String, Long> children = directories.stream()
            .collect(Collectors.groupingBy(folder -> folder.parentId, Collectors.counting()));
        directories.sort(Comparator.comparing(folder -> scope.folderPath(folder.id)));
        for (LibraryFolderStore.Folder folder : directories) {
            List<LocalDocumentStore.Document> direct = byFolder.getOrDefault(folder.id, Collections.emptyList());
            Row row = sheet.createRow(sheet.getLastRowNum() + 1);
            cell(row, 0, formats.text).setCellValue(scope.folderPath(folder.id));
            cell(row, 1, formats.number).setCellValue(children.getOrDefault(folder.id, 0L));
            cell(row, 2, formats.number).setCellValue(direct.size());
            cell(row, 3, formats.number).setCellValue(direct.stream().mapToLong(LocalDocumentStore.Document::getSize).sum());
        }
        sheet.setAutoFilter(new CellRangeAddress(0, sheet.getLastRowNum(), 0, headers.length - 1));
    }

    private static void writeFiles(XSSFWorkbook workbook, LibraryFolderScope scope, List<LocalDocumentStore.Document> files, Formats formats) {
        String[] headers = {"文件夹路径", "文件名", "格式", "大小（字节）", "更新时间（北京时间）", "文档 ID"};
        Sheet sheet = sheet(workbook, "文件清单", formats.header, headers, 66, 52, 12, 20, 25, 40);
        files.sort(Comparator.comparing((LocalDocumentStore.Document file) -> scope.pathFor(file.getId()))
            .thenComparing(LocalDocumentStore.Document::getName, String.CASE_INSENSITIVE_ORDER)
            .thenComparing(LocalDocumentStore.Document::getId));
        for (LocalDocumentStore.Document file : files) {
            Row row = sheet.createRow(sheet.getLastRowNum() + 1);
            cell(row, 0, formats.text).setCellValue(scope.pathFor(file.getId()));
            cell(row, 1, formats.text).setCellValue(file.getName());
            cell(row, 2, formats.text).setCellValue(file.getFileType().toUpperCase(Locale.ROOT));
            cell(row, 3, formats.number).setCellValue(file.getSize());
            cell(row, 4, formats.date).setCellValue(LocalDateTime.ofInstant(file.getUpdatedAt(), DISPLAY_TIME));
            cell(row, 5, formats.text).setCellValue(file.getId());
        }
        sheet.setAutoFilter(new CellRangeAddress(0, sheet.getLastRowNum(), 0, headers.length - 1));
    }

    private static Sheet sheet(XSSFWorkbook workbook, String name, CellStyle style, String[] headers, int... widths) {
        Sheet sheet = workbook.createSheet(name);
        sheet.createFreezePane(0, 1);
        Row first = sheet.createRow(0);
        first.setHeightInPoints(25);
        for (int column = 0; column < headers.length; column++) {
            sheet.setColumnWidth(column, widths[column] * WIDTH_UNIT);
            cell(first, column, style).setCellValue(headers[column]);
        }
        return sheet;
    }

    private static Cell cell(Row row, int column, CellStyle style) {
        Cell cell = row.createCell(column);
        cell.setCellStyle(style);
        return cell;
    }

    /** 共用样式避免为每行重复生成样式定义，数字和日期保留 Excel 类型。@author WangYunL */
    private static final class Formats {
        private final CellStyle header;
        private final CellStyle text;
        private final CellStyle number;
        private final CellStyle date;

        private Formats(XSSFWorkbook workbook) {
            header = workbook.createCellStyle();
            Font font = workbook.createFont();
            font.setBold(true);
            font.setColor(IndexedColors.WHITE.getIndex());
            header.setFont(font);
            header.setFillForegroundColor(IndexedColors.DARK_BLUE.getIndex());
            header.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            header.setVerticalAlignment(VerticalAlignment.CENTER);
            text = workbook.createCellStyle();
            text.setWrapText(true);
            text.setVerticalAlignment(VerticalAlignment.TOP);
            number = workbook.createCellStyle();
            number.setDataFormat(workbook.createDataFormat().getFormat("#,##0"));
            number.setVerticalAlignment(VerticalAlignment.TOP);
            date = workbook.createCellStyle();
            date.setDataFormat(workbook.createDataFormat().getFormat("yyyy-mm-dd hh:mm:ss"));
            date.setVerticalAlignment(VerticalAlignment.TOP);
        }
    }
}
