package com.onlyoffice.workbook.copy;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.workbook.xml.WorkbookRuleXml;

import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.XSSFChartSheet;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashSet;
import java.util.Set;

/**
 * 独立校验文本空格清理的选区、模式和实际确认的单元格。
 *
 * @author WangYunL
 * @since 2026-12-20
 */
final class WorkbookTrimRequest {
    static final int MAX_CHANGES = 5000;
    private static final int MAX_ROWS = 10000;
    private static final int MAX_CELLS = 100000;
    private static final int MAX_ADDRESS = 12;
    private static final int MAX_RANGE_LENGTH = 24;
    private static final int MAX_BOUNDS = 2;
    private static final String EDGES = "edges";
    private static final String COMPACT = "compact";
    final XSSFSheet sheet;
    final CellRangeAddress range;
    final boolean header;
    final boolean compact;
    final boolean wideSpaces;

    /**
     * 预览和下载均重新校验同一组参数，禁止参数缺失时隐式切换清理方式。
     *
     * @param workbook 当前已授权的工作簿
     * @param request 浏览器发送的清理选项
     * @author WangYunL
     * @since 2026-12-20
     */
    WorkbookTrimRequest(XSSFWorkbook workbook, JsonNode request) {
        sheet = requireSheet(workbook, request.path("sheet"));
        range = requireRange(request.path("range").textValue());
        String mode = request.path("mode").textValue();
        if (!EDGES.equals(mode) && !COMPACT.equals(mode)) {
            throw invalid("请选择清理首尾空格或合并连续空格");
        }
        compact = COMPACT.equals(mode);
        header = option(request.path("header"));
        wideSpaces = option(request.path("wideSpaces"));
    }

    /**
     * 限制为当前工作簿中的普通、未保护工作表。
     *
     * @param workbook 当前工作簿
     * @param number 工作表原始编号
     * @return 对应工作表
     * @author WangYunL
     * @since 2026-12-20
     */
    private static XSSFSheet requireSheet(XSSFWorkbook workbook, JsonNode number) {
        if (!number.isIntegralNumber() || !number.canConvertToInt()) {
            throw invalid("请选择普通工作表");
        }
        int index = number.intValue();
        if (index < 0 || index >= workbook.getNumberOfSheets()) {
            throw invalid("工作表编号超出原稿范围");
        }
        XSSFSheet selected = workbook.getSheetAt(index);
        if (selected instanceof XSSFChartSheet || selected.getProtect()) {
            throw invalid("请选择未受工作表保护的普通工作表");
        }
        return selected;
    }

    /**
     * 接受连续矩形或一个地址，先检查工作表边界，再核对扫描上限。
     *
     * @param value 用户选定的范围
     * @return 已校验的矩形范围
     * @author WangYunL
     * @since 2026-12-20
     */
    private static CellRangeAddress requireRange(String value) {
        if (value == null || value.length() > MAX_RANGE_LENGTH) {
            throw invalid("请输入连续范围，例如 A1:D200");
        }
        String[] bounds = value.trim().split(":", -1);
        if (bounds.length > MAX_BOUNDS) {
            throw invalid("一次只能清理一个连续范围");
        }
        CellReference first = WorkbookRuleXml.requireCell(bounds[0]);
        CellReference last = bounds.length == 1 ? first : WorkbookRuleXml.requireCell(bounds[1]);
        int rows = last.getRow() - first.getRow() + 1;
        int columns = last.getCol() - first.getCol() + 1;
        if (rows < 1 || columns < 1) {
            throw invalid("请从左上到右下指定范围");
        }
        if (rows > MAX_ROWS || (long) rows * columns > MAX_CELLS) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "清理范围最多支持 10000 行、100000 个位置");
        }
        return new CellRangeAddress(first.getRow(), last.getRow(), first.getCol(), last.getCol());
    }

    /**
     * 选项必须明确指定为布尔值。
     *
     * @param value 表头或扩展空格选项
     * @return 选项值
     * @author WangYunL
     * @since 2026-12-20
     */
    private static boolean option(JsonNode value) {
        if (!value.isBoolean()) {
            throw invalid("请以布尔值指定表头与全角、不换行空格选项");
        }
        return value.booleanValue();
    }

    /**
     * 下载仅接收明确的单元格地址，规范化后拒绝重复选择。
     *
     * @param request 下载请求
     * @return 需要与重新计算的候选清单核对的地址集合
     * @author WangYunL
     * @since 2026-12-20
     */
    static Set<String> selected(JsonNode request) {
        JsonNode items = request.path("selected");
        if (!items.isArray() || items.isEmpty()) {
            throw invalid("请至少勾选一处需要清理的文字");
        }
        if (items.size() > MAX_CHANGES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "一次最多选择 5000 处文字");
        }
        Set<String> addresses = new HashSet<>(items.size());
        for (JsonNode item : items) {
            String raw = item.textValue();
            if (raw == null || raw.length() > MAX_ADDRESS) {
                throw invalid("请提供有效的单元格地址");
            }
            if (!addresses.add(WorkbookRuleXml.requireCell(raw).formatAsString())) {
                throw invalid("不能重复选择同一单元格");
            }
        }
        return addresses;
    }

    /**
     * 生成可由工作台直接提示的参数异常。
     *
     * @param message 校验说明
     * @return 参数无效响应
     * @author WangYunL
     * @since 2026-12-20
     */
    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
