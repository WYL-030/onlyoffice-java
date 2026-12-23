package com.onlyoffice.workbook.print;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.workbook.comparison.WorkbookComparisonSource;

import org.apache.poi.ss.usermodel.SheetVisibility;
import org.apache.poi.ss.util.CellRangeAddress;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 将已选版式应用到独立 XLSX，工作表顺序和可见性以原件为准。@author WangYunL */
public final class WorkbookPrintLayoutCopy {
    private static final String SHEETS = "sheets";
    private static final String SHEET = "sheet";
    private static final String COPY_SUFFIX = "-打印设置副本.xlsx";

    private WorkbookPrintLayoutCopy() {
    }

    static List<WorkbookPrintBatchSources.Selection> readSelection(JsonNode request) {
        if (request.has(SHEETS)) {
            if (request.has(SHEET)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择单表或多表设置");
            }
            return WorkbookPrintBatchSources.readSelection(request);
        }
        JsonNode sheet = request.path(SHEET);
        if (!sheet.isTextual() || sheet.textValue().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择应用打印设置的工作表");
        }
        return Collections.singletonList(new WorkbookPrintBatchSources.Selection(sheet.textValue(), request));
    }

    public static String write(WorkbookComparisonSource source, List<WorkbookPrintBatchSources.Selection> selection, Path output)
        throws IOException {
        Map<Integer, CellRangeAddress> areas = new HashMap<>(selection.size());
        Map<Integer, WorkbookTemporaryPrintLayout> layouts = new HashMap<>(selection.size());
        for (WorkbookPrintBatchSources.Selection item : selection) {
            int index = source.workbook.getSheetIndex(item.name);
            if (index < 0 || source.workbook.getSheetVisibility(index) != SheetVisibility.VISIBLE) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "所选工作表不存在或处于隐藏状态");
            }
            if (item.area != null) {
                areas.put(index, item.area);
            }
            if (item.layout != null) {
                layouts.put(index, item.layout);
            }
        }
        if (areas.isEmpty() && layouts.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请先填写临时范围或版式");
        }
        WorkbookPrintPackage.write(source, areas, layouts, null, output);
        String stem = source.name.substring(0, source.name.lastIndexOf('.'));
        int limit = LocalDocumentStore.MAX_FILENAME_LENGTH - COPY_SUFFIX.length();
        if (stem.length() > limit) {
            int end = Character.isHighSurrogate(stem.charAt(limit - 1)) ? limit - 1 : limit;
            stem = stem.substring(0, end);
        }
        return stem + COPY_SUFFIX;
    }
}
