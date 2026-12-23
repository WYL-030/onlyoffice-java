package com.onlyoffice.workbook.copy;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.workbook.comparison.WorkbookComparisonSource;

import org.apache.poi.ss.SpreadsheetVersion;
import org.apache.poi.xssf.usermodel.XSSFChartSheet;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTWorkbook;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/** 生成只替换选定工作表 XML 的窗格副本。@author WangYunL */
public final class WorkbookFreezeCopy {
    private static final int MAX_SHEETS = 20;
    private static final String SUFFIX = "-冻结窗格副本.xlsx";

    private WorkbookFreezeCopy() {
    }

    public static String write(WorkbookComparisonSource source, JsonNode settings, Path output) throws IOException {
        XSSFWorkbook workbook = source.workbook;
        WorkbookWorksheetCopies.requireUnsigned(workbook, "窗格副本");
        if (workbook.isWindowsLocked()) {
            throw invalid("工作簿窗口已锁定，请先解除窗口保护");
        }
        int rows = count(settings.path("rows"), SpreadsheetVersion.EXCEL2007.getMaxRows(), "冻结行数");
        int columns = count(settings.path("columns"), SpreadsheetVersion.EXCEL2007.getMaxColumns(), "冻结列数");
        Map<String, XSSFSheet> parts = selection(workbook, settings.path("sheets"));
        CTWorkbook model = workbook.getCTWorkbook();
        int viewCount = model.isSetBookViews() ? Math.max(1, model.getBookViews().sizeOfWorkbookViewArray()) : 1;
        // 窗格规则沿用原实现，底层保留部件的写出与标签颜色共用。@author WangYunL
        WorkbookWorksheetCopies.write(source.snapshot, output, parts, "窗格副本",
            (sheet, copy) -> WorkbookFreezeSheetViews.apply(copy, rows, columns, viewCount));
        String name = source.document().getName();
        return name.substring(0, name.lastIndexOf('.')) + SUFFIX;
    }

    private static int count(JsonNode value, int sheetSize, String label) {
        int amount = value.asInt(-1);
        if (!value.isIntegralNumber() || !value.canConvertToInt() || amount < 0 || amount >= sheetSize) {
            throw invalid(label + "须为 0 至 " + (sheetSize - 1) + " 的整数");
        }
        return amount;
    }

    private static Map<String, XSSFSheet> selection(XSSFWorkbook workbook, JsonNode list) {
        if (!list.isArray() || list.isEmpty() || list.size() > MAX_SHEETS) {
            throw invalid("请选择 1 至 20 张普通工作表");
        }
        Map<String, XSSFSheet> parts = new HashMap<>(list.size());
        for (JsonNode value : list) {
            int index = count(value, workbook.getNumberOfSheets(), "工作表编号");
            XSSFSheet sheet = workbook.getSheetAt(index);
            if (sheet instanceof XSSFChartSheet) {
                throw invalid("图表工作表不支持冻结行或列");
            }
            String part = WorkbookWorksheetCopies.partName(sheet);
            if (parts.putIfAbsent(part, sheet) != null) {
                throw invalid("工作表编号不能重复");
            }
        }
        return parts;
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
