package com.onlyoffice.workbook.inspection;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/** 从公式中识别保存的数字外链编号，跳过字符串和表格结构化引用。@author WangYunL */
public final class WorkbookExternalFormula {
    private static final char DOUBLE_QUOTE = '"';
    private static final char APOSTROPHE = '\'';
    private static final char OPEN = '[';
    private static final char CLOSE = ']';
    private static final int MAX_DIGITS = 7;

    private WorkbookExternalFormula() {
    }

    public static Set<Integer> references(String formula) {
        if (formula == null || formula.indexOf(OPEN) < 0) {
            return Collections.emptySet();
        }
        Set<Integer> found = new LinkedHashSet<>();
        int bracketDepth = 0;
        for (int index = 0; index < formula.length(); index++) {
            char token = formula.charAt(index);
            // 结构化列名内的双引号是列名字符，继续保留方括号层级。@author WangYunL
            if (token == DOUBLE_QUOTE && bracketDepth == 0) {
                index = quotedEnd(formula, index, DOUBLE_QUOTE);
            } else if (token == APOSTROPHE) {
                if (bracketDepth > 0) {
                    index++;
                    continue;
                }
                int end = quotedEnd(formula, index, APOSTROPHE);
                if (end + 1 < formula.length() && formula.charAt(end + 1) == '!') {
                    quotedReference(formula, index, end, found);
                }
                index = end;
            } else if (token == OPEN) {
                int end = numericEnd(formula, index);
                if (bracketDepth == 0 && end >= 0 && externalBefore(formula, index) && externalAfter(formula, end)) {
                    add(formula, index, end, found);
                    index = end;
                } else {
                    bracketDepth++;
                }
            } else if (token == CLOSE && bracketDepth > 0) {
                bracketDepth--;
            }
        }
        return found;
    }

    /** 跳过完整的 Excel 引号段，连续两个引号表示字面字符。@author WangYunL */
    static int quotedEnd(String text, int start, char quote) {
        for (int index = start + 1; index < text.length(); index++) {
            if (text.charAt(index) == quote) {
                if (index + 1 >= text.length() || text.charAt(index + 1) != quote) {
                    return index;
                }
                index++;
            }
        }
        return text.length();
    }

    private static void quotedReference(String formula, int quote, int end, Set<Integer> found) {
        int start = quote + 1;
        if (start < end && formula.charAt(start) == OPEN) {
            int finish = numericEnd(formula, start);
            if (finish >= 0 && finish < end) {
                add(formula, start, finish, found);
            }
        }
    }

    private static int numericEnd(String formula, int bracket) {
        int start = bracket + 1;
        int index = start;
        while (index < formula.length() && index - start < MAX_DIGITS && asciiDigit(formula.charAt(index))) {
            index++;
        }
        return index > start && index < formula.length() && formula.charAt(index) == CLOSE ? index : -1;
    }

    private static boolean asciiDigit(char token) {
        return token >= '0' && token <= '9';
    }

    private static boolean externalBefore(String formula, int index) {
        return index == 0 || !nameCharacter(formula.charAt(index - 1));
    }

    private static boolean externalAfter(String formula, int end) {
        if (end + 1 >= formula.length()) {
            return false;
        }
        char next = formula.charAt(end + 1);
        return next == '!' || next == APOSTROPHE || nameCharacter(next);
    }

    private static boolean nameCharacter(char token) {
        return Character.isLetterOrDigit(token) || token == '_' || token == '.' || token == '\\';
    }

    private static void add(String formula, int start, int end, Set<Integer> found) {
        int slot = Integer.parseInt(formula.substring(start + 1, end));
        if (slot > 0) {
            found.add(slot);
        }
    }
}
