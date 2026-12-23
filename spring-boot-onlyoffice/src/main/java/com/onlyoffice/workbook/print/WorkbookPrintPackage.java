package com.onlyoffice.workbook.print;

import com.onlyoffice.workbook.comparison.WorkbookComparisonSource;

import org.apache.poi.ss.usermodel.SheetVisibility;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTBookView;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTBookViews;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTWorkbook;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.STSheetState;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.WorkbookDocument;
import org.springframework.util.StreamUtils;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/** 打印预览和下载副本共用部件复制，仅改动需要替换的工作簿和工作表 XML。@author WangYunL */
final class WorkbookPrintPackage {
    private WorkbookPrintPackage() {
    }

    static void write(WorkbookComparisonSource source, Map<Integer, CellRangeAddress> areas,
                      Map<Integer, WorkbookTemporaryPrintLayout> layouts, Integer activeSheet, Path output) throws IOException {
        XSSFWorkbook model = source.workbook;
        String workbookEntry = model.getPackagePart().getPartName().getName().substring(1);
        Map<String, Integer> sheetEntries = new HashMap<>(layouts.size());
        layouts.forEach((index, layout) -> {
            if (layout.hasPageSetup()) {
                String entry = model.getSheetAt(index).getPackagePart().getPartName().getName().substring(1);
                sheetEntries.put(entry, index);
            }
        });
        boolean updateWorkbook = activeSheet != null || !areas.isEmpty() || layouts.values().stream().anyMatch(layout -> layout.titles != null);
        boolean found = false;
        try (ZipFile input = new ZipFile(source.snapshot.toFile());
             ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(output)))) {
            Enumeration<? extends ZipEntry> entries = input.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                zip.putNextEntry(new ZipEntry(entry.getName()));
                Integer sheet = sheetEntries.remove(entry.getName());
                if (workbookEntry.equals(entry.getName())) {
                    found = true;
                    if (updateWorkbook) {
                        workbookView(model, activeSheet, areas, layouts).save(zip);
                    } else {
                        copy(input, zip, entry);
                    }
                } else if (sheet != null) {
                    layouts.get(sheet).copy(model.getSheetAt(sheet).getCTWorksheet()).save(zip);
                } else if (!entry.isDirectory()) {
                    copy(input, zip, entry);
                }
                zip.closeEntry();
            }
        }
        if (!found || !sheetEntries.isEmpty()) {
            throw new IOException("打印工作簿缺少所需部件");
        }
    }

    private static void copy(ZipFile source, ZipOutputStream target, ZipEntry entry) throws IOException {
        try (InputStream content = source.getInputStream(entry)) {
            StreamUtils.copy(content, target);
        }
    }

    /** 区域、标题与当前预览表共同写入同一工作簿 XML。@author WangYunL */
    private static WorkbookDocument workbookView(XSSFWorkbook model, Integer activeSheet, Map<Integer, CellRangeAddress> areas,
                                                 Map<Integer, WorkbookTemporaryPrintLayout> layouts) {
        WorkbookDocument document = WorkbookDocument.Factory.newInstance();
        document.setWorkbook(model.getCTWorkbook());
        CTWorkbook workbook = document.getWorkbook();
        if (activeSheet != null) {
            isolateSheet(model, workbook, activeSheet);
        }
        areas.forEach((index, area) -> WorkbookTemporaryPrintArea.apply(workbook, index, model.getSheetName(index), area));
        layouts.forEach((index, layout) -> {
            if (layout.titles != null) {
                layout.titles.apply(workbook, index, model.getSheetAt(index));
            }
        });
        return document;
    }

    /** 仅 PDF 预览用临时单表可见性，下载副本保留工作簿原视图。@author WangYunL */
    private static void isolateSheet(XSSFWorkbook model, CTWorkbook workbook, int selected) {
        for (int index = 0; index < model.getNumberOfSheets(); index++) {
            if (index != selected && model.getSheetVisibility(index) == SheetVisibility.VISIBLE) {
                workbook.getSheets().getSheetArray(index).setState(STSheetState.HIDDEN);
            }
        }
        CTBookViews views = workbook.isSetBookViews() ? workbook.getBookViews() : workbook.addNewBookViews();
        if (views.getWorkbookViewList().isEmpty()) {
            views.addNewWorkbookView();
        }
        for (CTBookView view : views.getWorkbookViewList()) {
            view.setActiveTab(selected);
            view.setFirstSheet(selected);
        }
    }
}
