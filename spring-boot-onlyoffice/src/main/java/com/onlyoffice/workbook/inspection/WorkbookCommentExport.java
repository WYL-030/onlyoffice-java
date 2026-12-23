package com.onlyoffice.workbook.inspection;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.workbook.comparison.WorkbookComparison;
import com.onlyoffice.workbook.xml.WorkbookRuleXml;

import org.apache.poi.ss.util.CellAddress;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** 在一个授权保存版本内批量读取筛选条目的完整正文与回复。@author WangYunL */
final class WorkbookCommentExport {
    private static final int MAX_SELECTION = 2000;
    private static final int MAX_CHARACTERS = 3 * 1024 * 1024;
    private static final int MAX_SHEET_NAME = 31;
    private static final int MAX_ADDRESS = 12;
    final String revision;
    private final List<Selection> rows;

    private WorkbookCommentExport(String revision, List<Selection> rows) {
        this.revision = revision;
        this.rows = rows;
    }

    static WorkbookCommentExport parse(JsonNode request) {
        JsonNode rows = request.path("rows");
        if (!rows.isArray() || rows.isEmpty() || rows.size() > MAX_SELECTION) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择 1 至 2,000 条已保存批注");
        }
        List<Selection> selection = new ArrayList<>(rows.size());
        for (JsonNode row : rows) {
            selection.add(new Selection(row));
        }
        return new WorkbookCommentExport(request.path("revision").asText(), selection);
    }

    /** 每张工作表只读取一次，按请求顺序返回内容，超限时整体失败。@author WangYunL */
    List<String> read(XSSFWorkbook book) throws IOException {
        WorkbookComparison.checkWorkbook(book);
        WorkbookCellCommentReader reader = new WorkbookCellCommentReader(book);
        WorkbookCellComments[] loaded = new WorkbookCellComments[book.getNumberOfSheets()];
        List<String> content = new ArrayList<>(rows.size());
        int remaining = MAX_CHARACTERS;
        for (Selection row : rows) {
            int index = WorkbookRuleXml.requireSheet(book, row.sheet);
            WorkbookCellComments comments = loaded[index];
            if (comments == null) {
                comments = reader.read(book.getSheetAt(index));
                loaded[index] = comments;
            }
            String text = WorkbookCommentInventory.find(comments.cells.get(row.address), row.number).text;
            remaining -= text.length();
            if (remaining < 0) {
                throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "完整批注超过本次导出上限，请缩小筛选范围");
            }
            content.add(text);
        }
        return content;
    }

    /** 标识只包含来源表、单格地址和原始序号，不接收客户端提交的批注正文。@author WangYunL */
    private static final class Selection {
        private final String sheet;
        private final CellAddress address;
        private final int number;

        Selection(JsonNode row) {
            JsonNode sequence = row.path("number");
            if (!sequence.isIntegralNumber() || !sequence.canConvertToInt() || sequence.intValue() < 1) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "批注导出序号无效");
            }
            sheet = row.path("sheet").asText("");
            String raw = row.path("address").asText("");
            if (sheet.isEmpty() || sheet.length() > MAX_SHEET_NAME || raw.length() > MAX_ADDRESS) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "批注导出位置无效");
            }
            CellReference cell = WorkbookRuleXml.requireCell(raw);
            address = new CellAddress(cell.getRow(), cell.getCol());
            number = sequence.intValue();
        }
    }
}
