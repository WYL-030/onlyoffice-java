package com.onlyoffice.workbook.copy;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.xmlbeans.XmlObject;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTCalcPr;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTCell;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTWorkbook;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.WorkbookDocument;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 清空录入区和清理文本副本共用的公式范围保护与重算设置。
 *
 * @author WangYunL
 * @since 2026-12-20
 */
final class WorkbookInputProtection {
    private final CellRangeAddress range;
    private final int width;
    private final BitSet protectedCells = new BitSet();

    /**
     * 将工作表中的公式范围与本次有界选区求交。
     *
     * @param range 已校验的连续选区
     * @param formulas 所在工作表的全部显式公式范围
     * @author WangYunL
     * @since 2026-12-20
     */
    WorkbookInputProtection(CellRangeAddress range, List<CellRangeAddress> formulas) {
        this.range = range;
        width = range.getLastColumn() - range.getFirstColumn() + 1;
        for (CellRangeAddress area : formulas) {
            markRange(area);
        }
    }

    /**
     * 先扫描整表，纳入主公式在选区之外的数组及共享公式结果区。
     *
     * @param sheet 当前工作表
     * @return 公式声明的结果范围
     * @author WangYunL
     * @since 2026-12-20
     */
    static List<CellRangeAddress> formulaRanges(XSSFSheet sheet) {
        List<CellRangeAddress> formulas = new ArrayList<>();
        for (Row row : sheet) {
            for (Cell cell : row) {
                CTCell stored = ((XSSFCell) cell).getCTCell();
                if (stored.isSetF() && stored.getF().isSetRef()) {
                    formulas.add(formulaArea(stored.getF().getRef()));
                }
            }
        }
        return formulas;
    }

    /**
     * 无法解析保护范围时终止生成，避免修改不确定的值。
     *
     * @param reference 公式引用
     * @return 工作表地址范围
     * @author WangYunL
     * @since 2026-12-20
     */
    private static CellRangeAddress formulaArea(String reference) {
        try {
            return CellRangeAddress.valueOf(reference);
        } catch (IllegalArgumentException malformed) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "无法确认部分公式的保护范围，请在编辑器中核对后再试");
        }
    }

    /**
     * 保留原计算配置与缓存，只在副本中请求打开后重新计算。
     *
     * @param workbook 输入工作簿
     * @return 需要替换的工作簿 XML 部件
     * @author WangYunL
     * @since 2026-12-20
     */
    static Map<String, XmlObject> recalculate(XSSFWorkbook workbook) {
        WorkbookDocument body = WorkbookDocument.Factory.newInstance();
        body.setWorkbook(workbook.getCTWorkbook());
        CTWorkbook model = body.getWorkbook();
        CTCalcPr calc = model.isSetCalcPr() ? model.getCalcPr() : model.addNewCalcPr();
        calc.setFullCalcOnLoad(true);
        String name = workbook.getPackagePart().getPartName().getName().substring(1);
        return Collections.singletonMap(name, body);
    }

    /**
     * 核查单元格自身公式和其他单元格声明的结果区。
     *
     * @param cell 已在选区内的单元格
     * @return 需要原样保留公式或结果时为真
     * @author WangYunL
     * @since 2026-12-20
     */
    boolean isFormula(XSSFCell cell) {
        return cell.getCTCell().isSetF() || protectedCells.get(position(cell.getRowIndex(), cell.getColumnIndex()));
    }

    /**
     * 将与选区重合的每行标记为保护位置。
     *
     * @param area 一段公式范围
     * @author WangYunL
     * @since 2026-12-20
     */
    private void markRange(CellRangeAddress area) {
        int firstColumn = Math.max(area.getFirstColumn(), range.getFirstColumn());
        int lastColumn = Math.min(area.getLastColumn(), range.getLastColumn());
        if (firstColumn > lastColumn) {
            return;
        }
        int firstRow = Math.max(area.getFirstRow(), range.getFirstRow());
        int lastRow = Math.min(area.getLastRow(), range.getLastRow());
        for (int row = firstRow; row <= lastRow; row++) {
            protectedCells.set(position(row, firstColumn), position(row, lastColumn) + 1);
        }
    }

    /**
     * 将选区内的工作表坐标转换为位图下标。
     *
     * @param row 工作表行号，从零开始
     * @param column 工作表列号，从零开始
     * @return 保护位图下标
     * @author WangYunL
     * @since 2026-12-20
     */
    private int position(int row, int column) {
        return (row - range.getFirstRow()) * width + column - range.getFirstColumn();
    }
}
