package com.onlyoffice.workbook.comparison;

import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFRow;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTCellProtection;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTXf;

/** 读取单元格保存的锁定和隐藏公式标记，独立于所属工作表的启用状态。@author WangYunL */
public enum WorkbookCellProtection {
    /** 锁定单元格并显示公式。 */
    LOCKED(true, false),
    /** 锁定单元格并隐藏公式。 */
    LOCKED_HIDDEN(true, true),
    /** 单元格可编辑且显示公式。 */
    UNLOCKED(false, false),
    /** 单元格可编辑但隐藏公式。 */
    UNLOCKED_HIDDEN(false, true);

    private final boolean locked;
    private final boolean hidden;

    WorkbookCellProtection(boolean locked, boolean hidden) {
        this.locked = locked;
        this.hidden = hidden;
    }

    public static WorkbookCellProtection read(XSSFSheet sheet, int row, Integer column) {
        if (sheet == null || column == null) {
            return null;
        }
        XSSFRow line = sheet.getRow(row);
        XSSFCell cell = line == null ? null : line.getCell(column);
        XSSFCellStyle style = WorkbookCellAppearance.effective(sheet, line, cell, column);
        CTXf direct = style.getCoreXf();
        CTXf inherited = style.getStyleXf();
        CTCellProtection base = inherited == null ? null : active(inherited);
        CTCellProtection local = active(direct);
        boolean locked = local != null && local.isSetLocked() ? local.getLocked()
            : base == null || !base.isSetLocked() || base.getLocked();
        boolean hidden = local != null && local.isSetHidden() ? local.getHidden()
            : base != null && base.isSetHidden() && base.getHidden();
        if (locked) {
            return hidden ? LOCKED_HIDDEN : LOCKED;
        }
        return hidden ? UNLOCKED_HIDDEN : UNLOCKED;
    }

    private static CTCellProtection active(CTXf definition) {
        return definition.isSetApplyProtection() && !definition.getApplyProtection() ? null : definition.getProtection();
    }

    /** 只输出样式标记，包含公式的单元格仍使用原有公式对照。@author WangYunL */
    public WorkbookComparisonCell describe() {
        return WorkbookComparisonCell.structure((locked ? "已锁定" : "未锁定") + "\n公式 · " + (hidden ? "隐藏" : "显示"));
    }
}
