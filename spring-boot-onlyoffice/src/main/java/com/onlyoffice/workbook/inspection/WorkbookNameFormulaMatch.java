package com.onlyoffice.workbook.inspection;

import java.util.Locale;
import java.util.Set;

/** 匹配公式保存的名称标记，按 Excel 的工作表作用域区分同名项。@author WangYunL */
final class WorkbookNameFormulaMatch {
    private final String name;
    private final String scope;
    private final boolean table;
    private final Set<String> localScopes;

    WorkbookNameFormulaMatch(String name, String scope, boolean table, Set<String> localScopes) {
        this.name = name;
        this.scope = scope;
        this.table = table;
        this.localScopes = localScopes;
    }

    boolean matches(String expression, String sheet) {
        boolean found = false;
        String qualifier = null;
        for (int index = 0; index < expression.length();) {
            char token = expression.charAt(index);
            if (Character.isWhitespace(token)) {
                index++;
                continue;
            }
            if (token == '\'' || token == '"') {
                int end = WorkbookExternalFormula.quotedEnd(expression, index, token);
                int next = end + 1;
                if (token == '\'' && at(expression, next, '!')) {
                    String tab = expression.substring(index + 1, end).replace("''", "'");
                    boolean internal = !externalPrefix(expression, index) && tab.indexOf('[') < 0 && tab.indexOf(':') < 0;
                    qualifier = internal ? tab : "";
                    index = next + 1;
                    continue;
                }
                index = next;
            } else if (token == '[') {
                boolean separated = index == 0 || !word(expression.charAt(index - 1));
                index = afterBrackets(expression, index);
                if (at(expression, index, '!')) {
                    qualifier = "";
                    index++;
                    continue;
                }
                if (separated && index < expression.length() && word(expression.charAt(index))) {
                    qualifier = "";
                    continue;
                }
            } else if (word(token)) {
                int end = index + 1;
                while (end < expression.length() && word(expression.charAt(end))) {
                    end++;
                }
                String identifier = expression.substring(index, end);
                if (at(expression, end, '!')) {
                    qualifier = externalPrefix(expression, index) ? "" : identifier;
                    index = end + 1;
                    continue;
                }
                int next = afterSpaces(expression, end);
                boolean namedReference = name.equalsIgnoreCase(identifier) && (table || !at(expression, next, '['));
                if (at(expression, next, '(')) {
                    if (localBinding(identifier)) {
                        return false;
                    }
                } else if (namedReference && matchesScope(sheet, qualifier)) {
                    found = true;
                }
                index = end;
            } else {
                index++;
            }
            qualifier = null;
        }
        return found;
    }

    private boolean matchesScope(String sheet, String qualifier) {
        if (qualifier != null) {
            return scope != null && scope.equalsIgnoreCase(qualifier);
        }
        return scope == null ? !localScopes.contains(sheet.toLowerCase(Locale.ROOT)) : scope.equalsIgnoreCase(sheet);
    }

    private static boolean at(String text, int index, char ch) {
        return index < text.length() && text.charAt(index) == ch;
    }

    private static boolean externalPrefix(String expression, int start) {
        return start > 0 && (expression.charAt(start - 1) == ']' || expression.charAt(start - 1) == ':');
    }

    private static int afterSpaces(String text, int start) {
        int end = start;
        while (end < text.length() && Character.isWhitespace(text.charAt(end))) {
            end++;
        }
        return end;
    }

    /** 结构化列名中的紧邻单引号用于转义下一个特殊符号。@author WangYunL */
    private static int afterBrackets(String text, int start) {
        int depth = 0;
        for (int index = start; index < text.length(); index++) {
            char token = text.charAt(index);
            if (token == '\'') {
                index++;
            } else if (token == '[') {
                depth++;
            } else if (token == ']' && --depth == 0) {
                return index + 1;
            }
        }
        return text.length();
    }

    private static boolean word(char token) {
        return Character.isLetterOrDigit(token) || Character.getType(token) == Character.NON_SPACING_MARK
            || token == '_' || token == '.' || token == '\\' || token == '$' || token == '#';
    }

    /** 避免把 LET 或 LAMBDA 的局部变量误识别为工作簿名称。@author WangYunL */
    private static boolean localBinding(String identifier) {
        String upper = identifier.toUpperCase(Locale.ROOT);
        return "LET".equals(upper) || "LAMBDA".equals(upper) || "_XLFN.LET".equals(upper) || "_XLFN.LAMBDA".equals(upper);
    }
}
