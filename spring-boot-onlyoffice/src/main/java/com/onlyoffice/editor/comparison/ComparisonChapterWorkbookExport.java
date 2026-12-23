package com.onlyoffice.editor.comparison;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.editor.EditorSessions;
import com.onlyoffice.web.DownloadResponses;
import com.onlyoffice.word.comparison.ComparisonNavigation;
import com.onlyoffice.word.comparison.WordTextStatisticsComparison;
import com.onlyoffice.word.inspection.WordChapterStatisticsWorkbook;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.servlet.http.HttpServletResponse;

/** 读取授权后的比较快照，在发送前生成章节统计工作簿。@author WangYunL */
final class ComparisonChapterWorkbookExport {
    private static final String XLSX_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    private ComparisonChapterWorkbookExport() {
    }

    static void download(EditorSessions.PreviewPair pair, ComparisonNavigation manifest, JsonNode request,
                         HttpServletResponse response) throws IOException {
        WordTextStatisticsComparison statistics = WordTextStatisticsComparison.compare(pair.original.snapshot, pair.revised.snapshot);
        String original = pair.original.document.getName();
        String revised = pair.revised.document.getName();
        Path output = Files.createTempFile("word-chapter-statistics-", ".xlsx");
        try {
            WordChapterStatisticsWorkbook.write(output, statistics, manifest, request, original, revised);
            int dot = revised.lastIndexOf('.');
            String stem = dot > 0 ? revised.substring(0, dot) : revised;
            String scope = request.has("chapterRows") ? "-筛选章节统计对照.xlsx" : "-全部章节统计对照.xlsx";
            DownloadResponses.sendAttachment(response, stem + scope, XLSX_TYPE, output);
        } finally {
            Files.deleteIfExists(output);
        }
    }
}
