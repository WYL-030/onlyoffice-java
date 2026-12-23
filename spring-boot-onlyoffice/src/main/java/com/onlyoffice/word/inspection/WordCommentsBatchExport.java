package com.onlyoffice.word.inspection;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.report.ReportDocumentAccess;
import com.onlyoffice.security.SessionIdentity;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Semaphore;
import java.util.regex.Pattern;

/** 先校验整个批次的读取权限，再从各源快照生成交接工作簿。@author WangYunL */
@Service
class WordCommentsBatchExport {
    private static final int MAX_FILES = 20;
    private static final Pattern DOCUMENT_ID = Pattern.compile("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}");
    private final LocalDocumentStore store;
    private final ReportDocumentAccess reports;
    private final WordOutlineInspection outline;
    private final Semaphore processing = new Semaphore(1);

    WordCommentsBatchExport(LocalDocumentStore store, ReportDocumentAccess reports, WordOutlineInspection outline) {
        this.store = store;
        this.reports = reports;
        this.outline = outline;
    }

    void write(JsonNode body, Path output) throws IOException {
        Status status = Status.parse(body.path("status").asText(Status.ALL.name()));
        List<LocalDocumentStore.Document> files = select(body.path("ids"));
        if (!processing.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "已有批注汇总正在生成，请稍后重试");
        }
        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            WordCommentsExportWorkbook result = new WordCommentsExportWorkbook(workbook);
            int order = 0;
            for (LocalDocumentStore.Document file : files) {
                result.add(++order, file, outline.fullComments(file), status);
            }
            result.write(output);
        } finally {
            processing.release();
        }
    }

    private List<LocalDocumentStore.Document> select(JsonNode ids) throws IOException {
        if (!ids.isArray() || ids.isEmpty() || ids.size() > MAX_FILES) {
            throw invalid("请选择 1 至 20 份 Word 文档");
        }
        Set<String> seen = new HashSet<>(ids.size());
        List<LocalDocumentStore.Document> files = new ArrayList<>(ids.size());
        for (JsonNode entry : ids) {
            String id = entry.asText("");
            if (!DOCUMENT_ID.matcher(id).matches() || !seen.add(id)) {
                throw invalid("文档编号无效或重复");
            }
            LocalDocumentStore.Document file = store.require(id);
            SessionIdentity.requireRead(reports, id, file.isInternal());
            if (file.format() != DocumentFormat.DOCX) {
                throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "批注汇总支持 DOCX 文档");
            }
            files.add(file);
        }
        return files;
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    /** 以根批注的讨论状态筛选整条讨论及其回复。@author WangYunL */
    enum Status {
        /** 汇总全部讨论。@author WangYunL */
        ALL,
        /** 汇总未解决讨论。@author WangYunL */
        OPEN,
        /** 汇总已解决讨论。@author WangYunL */
        RESOLVED;

        static Status parse(String value) {
            try {
                return valueOf(value);
            } catch (IllegalArgumentException failure) {
                throw invalid("批注状态筛选无效");
            }
        }

        boolean includes(boolean resolved) {
            return this == ALL || resolved == (this == RESOLVED);
        }
    }
}
