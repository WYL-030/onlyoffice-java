package com.onlyoffice.workbook.comparison.record;

import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** 记录可用编号数量与首批问题位置，问题总数不受明细展示上限影响。@author WangYunL */
final class WorkbookRecordCheck {
    private static final int MAX_ISSUES = 30;
    public final String sheet;
    public int records;
    public int issueCount;
    public final List<Issue> issues = new ArrayList<>();
    private final Consumer<Issue> output;

    WorkbookRecordCheck(String sheet, Consumer<Issue> output) {
        this.sheet = sheet;
        this.output = output;
    }

    void report(Integer row, ResponseStatusException failure) {
        issueCount++;
        if (output != null) {
            output.accept(new Issue(row, failure));
            return;
        }
        if (issues.size() < MAX_ISSUES) {
            issues.add(new Issue(row, failure));
        }
    }

    /** 行号为 Excel 的可见行号，表级问题只提供原始定位说明。@author WangYunL */
    static final class Issue {
        public final Integer row;
        public final String message;
        public final String address;
        public final String previousAddress;

        Issue(Integer row, ResponseStatusException failure) {
            this.row = row;
            this.message = failure.getReason();
            WorkbookRecordProblemException problem = failure instanceof WorkbookRecordProblemException ? (WorkbookRecordProblemException) failure : null;
            this.address = problem == null ? null : problem.address;
            this.previousAddress = problem == null ? null : problem.previousAddress;
        }
    }
}
