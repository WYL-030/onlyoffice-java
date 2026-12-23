package com.onlyoffice.workbook.print;

import com.onlyoffice.workbook.comparison.WorkbookComparisonSource;

import org.apache.poi.ss.usermodel.SheetVisibility;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.Closeable;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;

/** 从同一比较版本准备单表打印快照，保留用于计算的其它表和原始页面内容。@author WangYunL */
public final class WorkbookPrintSources implements Closeable {
    final Sheet original;
    final Sheet revised;

    private WorkbookPrintSources(Sheet original, Sheet revised) {
        this.original = original;
        this.revised = revised;
    }

    public static WorkbookPrintSources prepare(WorkbookComparisonSource original, WorkbookComparisonSource revised,
                                        String originalSheet, String revisedSheet) throws IOException {
        Sheet first = Sheet.prepare(original, originalSheet);
        try {
            return new WorkbookPrintSources(first, Sheet.prepare(revised, revisedSheet));
        } catch (IOException | RuntimeException failure) {
            if (first != null) {
                try {
                    first.close();
                } catch (IOException cleanup) {
                    failure.addSuppressed(cleanup);
                }
            }
            throw failure;
        }
    }

    @Override
    public void close() throws IOException {
        try {
            if (original != null) {
                original.close();
            }
        } finally {
            if (revised != null) {
                revised.close();
            }
        }
    }

    /** 单表来源仅调整工作簿视图和其它表的可见性，工作表部件按原始字节复制。@author WangYunL */
    public static final class Sheet implements Closeable {
        final String fileName;
        final String title;
        final String sheetName;
        final Path path;

        private Sheet(String fileName, String title, String sheetName, Path path) {
            this.fileName = fileName;
            this.title = title;
            this.sheetName = sheetName;
            this.path = path;
        }

        static Sheet prepare(WorkbookComparisonSource input, String sheetName) throws IOException {
            return prepare(input, sheetName, null, null);
        }

        public static Sheet prepare(WorkbookComparisonSource input, String sheetName, CellRangeAddress area,
                             WorkbookTemporaryPrintLayout layout) throws IOException {
            if (sheetName.isEmpty()) {
                return null;
            }
            XSSFWorkbook workbook = input.workbook;
            int selected = workbook.getSheetIndex(sheetName);
            if (selected < 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "所选打印工作表不存在");
            }
            if (workbook.getSheetVisibility(selected) != SheetVisibility.VISIBLE) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "所选工作表已隐藏，请选择可见工作表");
            }
            Path output = Files.createTempFile("workbook-print-", ".xlsx");
            boolean ready = false;
            try {
                WorkbookPrintPackage.write(input, area == null ? Collections.emptyMap() : Collections.singletonMap(selected, area),
                    layout == null ? Collections.emptyMap() : Collections.singletonMap(selected, layout), selected, output);
                String title = input.name.substring(0, input.name.lastIndexOf('.')) + "-" + workbook.getSheetName(selected);
                ready = true;
                return new Sheet(input.name, title, workbook.getSheetName(selected), output);
            } finally {
                if (!ready) {
                    Files.deleteIfExists(output);
                }
            }
        }

        @Override
        public void close() throws IOException {
            Files.deleteIfExists(path);
        }
    }
}
