package com.onlyoffice.workbook.copy;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.workbook.comparison.WorkbookComparisonSource;

import org.apache.poi.ss.usermodel.SheetVisibility;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTSheet;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.STSheetState;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.WorkbookDocument;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

/** 校验批量设置并为副本合成最终工作表可见性。@author WangYunL */
public final class WorkbookVisibilityCopy {
    private static final String SIGNATURE_ORIGIN = "http://schemas.openxmlformats.org/package/2006/relationships/digital-signature/origin";
    private static final String COPY_SUFFIX = "-工作表可见性副本.xlsx";

    private WorkbookVisibilityCopy() {
    }

    public static String write(WorkbookComparisonSource source, JsonNode changes, Path output) throws IOException {
        XSSFWorkbook workbook = source.workbook;
        if (workbook.isStructureLocked()) {
            throw invalid("工作簿结构已保护，请先在原应用中解除结构保护");
        }
        if (workbook.getPackage().getRelationshipsByType(SIGNATURE_ORIGIN).size() > 0) {
            throw invalid("工作簿包含数字签名，无法生成可见性副本");
        }
        WorkbookDocument document = WorkbookDocument.Factory.newInstance();
        document.setWorkbook(workbook.getCTWorkbook());
        Set<Integer> hiddenChanges = changeStates(workbook, document, changes);
        WorkbookVisibilityPackage.write(source, document, hiddenChanges, output);
        String name = source.document().getName();
        return name.substring(0, name.lastIndexOf('.')) + COPY_SUFFIX;
    }

    private static Set<Integer> changeStates(XSSFWorkbook workbook, WorkbookDocument document, JsonNode changes) {
        int count = workbook.getNumberOfSheets();
        if (!changes.isArray() || changes.isEmpty() || changes.size() > count) {
            throw invalid("请至少调整一张工作表");
        }
        Set<Integer> seen = new HashSet<>(changes.size());
        Set<Integer> hidden = new HashSet<>(changes.size());
        int modified = 0;
        for (JsonNode change : changes) {
            JsonNode indexNode = change.path("index");
            int index = indexNode.asInt(-1);
            if (!indexNode.isIntegralNumber() || !indexNode.canConvertToInt() || index < 0 || index >= count || !seen.add(index)) {
                throw invalid("工作表编号无效或重复");
            }
            SheetVisibility state = parseState(change.path("visibility").asText(""));
            if (state == workbook.getSheetVisibility(index)) {
                continue;
            }
            CTSheet sheet = document.getWorkbook().getSheets().getSheetArray(index);
            if (state == SheetVisibility.VISIBLE) {
                sheet.setState(STSheetState.VISIBLE);
            } else {
                sheet.setState(state == SheetVisibility.HIDDEN ? STSheetState.HIDDEN : STSheetState.VERY_HIDDEN);
                hidden.add(index);
            }
            modified++;
        }
        if (modified == 0) {
            throw invalid("工作表可见性尚未修改");
        }
        return hidden;
    }

    private static SheetVisibility parseState(String state) {
        try {
            return SheetVisibility.valueOf(state);
        } catch (IllegalArgumentException failure) {
            throw invalid("工作表可见性选项无效");
        }
    }

    static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
