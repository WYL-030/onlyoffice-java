package com.onlyoffice.workbook.comparison.record;

import com.onlyoffice.workbook.comparison.WorkbookComparisonCell;
import com.onlyoffice.workbook.inspection.WorkbookExternalFormula;
import com.onlyoffice.workbook.inspection.WorkbookExternalSources;
import com.onlyoffice.workbook.inspection.WorkbookExternalSources.Source;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/** 同编号的两个字段使用各自的外部链接表解析公式来源，编号变化本身不视为换源。@author WangYunL */
final class WorkbookExternalRecordLinks {
    private final WorkbookExternalSources original;
    private final WorkbookExternalSources revised;

    WorkbookExternalRecordLinks(XSSFWorkbook before, XSSFWorkbook after) {
        original = WorkbookExternalSources.read(before);
        revised = WorkbookExternalSources.read(after);
    }

    Difference difference(WorkbookComparisonCell originalCell, WorkbookComparisonCell revisedCell) {
        Set<String> before = dependencies(original, originalCell);
        Set<String> after = dependencies(revised, revisedCell);
        return before.equals(after) ? null : new Difference(before, after);
    }

    private static Set<String> dependencies(WorkbookExternalSources sources, WorkbookComparisonCell cell) {
        if (cell == null || cell.formula == null || sources.entries.isEmpty()) {
            return Collections.emptySet();
        }
        Set<String> files = new LinkedHashSet<>();
        for (int slot : WorkbookExternalFormula.references(cell.formula)) {
            Source source = sources.lookup(slot);
            if (source != null) {
                files.add(source.target.isEmpty() ? "[" + slot + "] " + source.sourceLabel() : source.target);
            }
        }
        return files;
    }

    /** 两侧均返回保存的来源描述，引用文件内容不参与字段比较。@author WangYunL */
    static final class Difference {
        final WorkbookComparisonCell before;
        final WorkbookComparisonCell after;

        private Difference(Set<String> original, Set<String> revised) {
            before = summary(original);
            after = summary(revised);
        }

        private static WorkbookComparisonCell summary(Set<String> sources) {
            return sources.isEmpty() ? null : WorkbookComparisonCell.structure(WorkbookExternalSources.excerpt(String.join("\n", sources)));
        }
    }
}
