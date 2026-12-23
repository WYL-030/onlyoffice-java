package com.onlyoffice.workbook.copy;

import org.apache.poi.ss.SpreadsheetVersion;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTCell;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTRst;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.STCellType;

import java.util.regex.Pattern;

/**
 * 按保存类型识别简单文本，仅归整本次选择的空格，不解释数值或公式。
 *
 * @author WangYunL
 * @since 2026-12-20
 */
final class WorkbookTrimText {
    private static final Pattern ESCAPED_CODE = Pattern.compile("_[xX][0-9A-Fa-f]{4}_");
    private static final char NORMAL = ' ';
    private static final char FULL_WIDTH = '\u3000';
    private static final char NON_BREAKING = '\u00A0';

    /** 只提供无状态的文本转换方法。@author WangYunL @since 2026-12-20 */
    private WorkbookTrimText() {
    }

    /**
     * 排除带特殊元数据、未明确存储位置或地址与实际位置不符的单元格。
     *
     * @param cell 扫描中的工作表单元格
     * @return 可以作为普通单元格继续检查时为真
     * @author WangYunL
     * @since 2026-12-20
     */
    static boolean ordinary(XSSFCell cell) {
        CTCell stored = cell.getCTCell();
        boolean metadata = stored.isSetCm() || stored.isSetVm() || stored.isSetExtLst() || stored.getPh();
        return !metadata && stored.isSetR() && cell.getAddress().formatAsString().equals(stored.getR());
    }

    /**
     * 只读取共享或内联的普通文本。富文本、注音和 OOXML 转义码原样保留。
     *
     * @param cell 已排除公式、非文本类型及元数据的单元格
     * @return 可原样写回的文本，无法确认时返回空引用
     * @author WangYunL
     * @since 2026-12-20
     */
    static String read(XSSFCell cell) {
        CTCell stored = cell.getCTCell();
        CTRst text;
        if (stored.getT() == STCellType.INLINE_STR && !stored.isSetV()) {
            text = stored.getIs();
        } else if (stored.getT() == STCellType.S && !stored.isSetIs()) {
            text = shared(cell);
        } else {
            return null;
        }
        if (text == null || !text.isSetT()) {
            return null;
        }
        boolean complex = text.sizeOfRArray() > 0 || text.sizeOfRPhArray() > 0 || text.isSetPhoneticPr();
        if (complex) {
            return null;
        }
        String value = text.getT();
        boolean tooLong = value.length() > SpreadsheetVersion.EXCEL2007.getMaxTextLength();
        return tooLong || ESCAPED_CODE.matcher(value).find() ? null : value;
    }

    /**
     * 不改动共享字符串表，无法解析的索引直接跳过。
     *
     * @param cell 原始共享文本单元格
     * @return 共享文本结构或空引用
     * @author WangYunL
     * @since 2026-12-20
     */
    private static CTRst shared(XSSFCell cell) {
        if (!cell.getCTCell().isSetV()) {
            return null;
        }
        try {
            return cell.getRichStringCellValue().getCTRst();
        } catch (IllegalArgumentException | IndexOutOfBoundsException invalidIndex) {
            // 共享表缺项或编号无效时，不能可靠地改为内联文本。@author WangYunL 2026-12-20
            return null;
        }
    }

    /**
     * 对整格空白统一保留，即使只选择清理普通空格也不改变混合空白。
     *
     * @param value 已读取的普通文本
     * @return 为空或仅含空白字符时为真
     * @author WangYunL
     * @since 2026-12-20
     */
    static boolean blank(String value) {
        return value.codePoints().allMatch(code -> Character.isWhitespace(code) || Character.isSpaceChar(code));
    }

    /**
     * 消除整格首尾空格，可选将内部连续空格折为一个普通空格。单个空格及换行、制表符保留。
     *
     * @param value 普通文本
     * @param request 当前选定的清理方式
     * @return 清理后的文字
     * @author WangYunL
     * @since 2026-12-20
     */
    static String clean(String value, WorkbookTrimRequest request) {
        int start = 0;
        int end = value.length();
        while (start < end && space(value.charAt(start), request.wideSpaces)) {
            start++;
        }
        while (start < end && space(value.charAt(end - 1), request.wideSpaces)) {
            end--;
        }
        if (!request.compact) {
            return value.substring(start, end);
        }
        StringBuilder result = new StringBuilder(end - start);
        for (int index = start; index < end; index++) {
            char current = value.charAt(index);
            if (space(current, request.wideSpaces)) {
                int first = index;
                while (index + 1 < end && space(value.charAt(index + 1), request.wideSpaces)) {
                    index++;
                }
                if (index > first) {
                    current = NORMAL;
                }
            }
            result.append(current);
        }
        return result.toString();
    }

    /**
     * 仅将明确选中的三种字符当作可清理空格。
     *
     * @param value 当前字符
     * @param wide 是否包含全角空格和不换行空格
     * @return 是否可清理
     * @author WangYunL
     * @since 2026-12-20
     */
    private static boolean space(char value, boolean wide) {
        return value == NORMAL || wide && (value == FULL_WIDTH || value == NON_BREAKING);
    }
}
