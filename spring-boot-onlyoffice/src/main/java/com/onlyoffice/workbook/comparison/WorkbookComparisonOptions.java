package com.onlyoffice.workbook.comparison;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.workbook.comparison.record.WorkbookRecordOptions;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** 比较、定位及导出使用同一配对方式和版本范围。@author WangYunL */
final class WorkbookComparisonOptions {
    final WorkbookRecordOptions records;
    final WorkbookSheetPairing pairing;

    private WorkbookComparisonOptions(WorkbookRecordOptions records, WorkbookSheetPairing pairing) {
        this.records = records;
        this.pairing = pairing;
    }

    static WorkbookComparisonOptions read(JsonNode request) {
        JsonNode requestedRecords = request.get("records");
        JsonNode sheetPairs = request.get("sheetPairs");
        JsonNode selectedOnly = request.get("selectedSheetsOnly");
        boolean explicitAddress = sheetPairs != null || selectedOnly != null;
        if (requestedRecords != null && explicitAddress) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "按编号匹配与指定工作表配对不能同时使用");
        }
        WorkbookRecordOptions records = requestedRecords == null ? null : WorkbookRecordOptions.compare(requestedRecords);
        return new WorkbookComparisonOptions(records, WorkbookSheetPairing.read(sheetPairs, selectedOnly));
    }

    String revisionScope() {
        return records == null ? pairing.revisionScope() : records.revisionScope();
    }
}
