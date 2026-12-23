package com.onlyoffice.workbook.inspection;

import java.util.ArrayList;
import java.util.List;

/** 保存单元格检查结果、实际计数与有限的可查看明细。@author WangYunL */
final class WorkbookFormulaReport {
    private static final int MAX_PROBLEMS = 2500;
    private static final int MAX_NOTICES = 1000;
    public final String revision;
    public final List<Sheet> sheets = new ArrayList<>();
    public final List<Finding> problems = new ArrayList<>();
    public final List<Finding> notices = new ArrayList<>();
    public final Counts counts = new Counts();

    WorkbookFormulaReport(String revision) {
        this.revision = revision;
    }

    void add(Sheet sheet, Finding finding) {
        counts.add(finding);
        sheet.counts.add(finding);
        if (finding.problem()) {
            if (problems.size() < MAX_PROBLEMS) {
                problems.add(finding);
            }
        } else if (notices.size() < MAX_NOTICES) {
            notices.add(finding);
        }
    }

    /** 每组保留原始工作表名称和隐藏状态，定位无需推测位置。@author WangYunL */
    static final class Sheet {
        public final int index;
        public final String name;
        public final String visibility;
        public final Counts counts = new Counts();
        public int inspectedFormulas;

        Sheet(int index, String name, String visibility) {
            this.index = index;
            this.name = name;
            this.visibility = visibility;
        }
    }

    /** 同一格可以满足多个规则，汇总的单元格数只计一次。@author WangYunL */
    static final class Counts {
        public int cells;
        public int problems;
        public int reference;
        public int error;
        public int external;
        public int uncached;

        void add(Finding value) {
            cells++;
            problems += value.problem() ? 1 : 0;
            reference += value.reference ? 1 : 0;
            error += value.error.isEmpty() ? 0 : 1;
            external += value.external.isEmpty() ? 0 : 1;
            uncached += value.uncached ? 1 : 0;
        }
    }

    /** 已保存的错误值保留原始代码，同时标明是否来自公式缓存。@author WangYunL */
    static final class Finding {
        public final int sheet;
        public final String address;
        public final String formula;
        public final String formulaAnchor;
        public final boolean reference;
        public final String error;
        public final boolean formulaResult;
        public final boolean uncached;
        public final String external;

        Finding(int sheet, String address, String formula, String formulaAnchor, boolean reference, String error,
                boolean formulaResult, boolean uncached, String external) {
            this.sheet = sheet;
            this.address = address;
            this.formula = formula;
            this.formulaAnchor = formulaAnchor;
            this.reference = reference;
            this.error = error;
            this.formulaResult = formulaResult;
            this.uncached = uncached;
            this.external = external;
        }

        boolean problem() {
            return reference || !error.isEmpty();
        }
    }
}
