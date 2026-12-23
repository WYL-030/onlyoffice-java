package com.onlyoffice.workbook.comparison.record;

import com.onlyoffice.workbook.comparison.WorkbookMarkManifest;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.util.function.Consumer;

/** 将完整检查清单写入临时 CSV，按两侧和源表行序输出。@author WangYunL */
public final class WorkbookRecordCheckCsv {
    private final Writer output;
    private final String originalName;
    private final String revisedName;

    public WorkbookRecordCheckCsv(Writer output, String originalName, String revisedName) throws IOException {
        this.output = output;
        this.originalName = originalName;
        this.revisedName = revisedName;
        output.write('\ufeff');
        WorkbookMarkManifest.line(output, "侧别", "源文件", "工作表", "行号", "问题", "问题单元格", "首次出现位置");
    }

    Consumer<WorkbookRecordCheck.Issue> side(boolean original, String sheet) {
        return issue -> {
            try {
                WorkbookMarkManifest.line(output, original ? "原表" : "新版", original ? originalName : revisedName,
                    sheet, issue.row == null ? null : issue.row.toString(), issue.message, issue.address, issue.previousAddress);
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        };
    }
}
