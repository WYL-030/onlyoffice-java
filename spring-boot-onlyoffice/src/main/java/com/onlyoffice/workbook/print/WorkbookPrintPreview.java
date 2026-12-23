package com.onlyoffice.workbook.print;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.conversion.ConversionService;
import com.onlyoffice.workbook.comparison.WorkbookComparisonResult;
import com.onlyoffice.workbook.comparison.WorkbookComparisonService;
import com.onlyoffice.workbook.inspection.WorkbookFormulaInspectionService;
import com.onlyoffice.workbook.xml.WorkbookArchiveBudget;

import org.apache.poi.ss.util.CellRangeAddress;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Semaphore;

/** 使用保存的单表快照生成用于左右核对的打印 PDF，释放请求产生的临时文件。@author WangYunL */
@Service
public class WorkbookPrintPreview {
    private static final long MAX_PREVIEW_BYTES = 48L * WorkbookArchiveBudget.MIB;
    private final WorkbookComparisonService comparison;
    private final ConversionService conversion;
    private final WorkbookFormulaInspectionService inspection;
    private final Semaphore printing = new Semaphore(1);

    WorkbookPrintPreview(WorkbookComparisonService comparison, ConversionService conversion, WorkbookFormulaInspectionService inspection) {
        this.comparison = comparison;
        this.conversion = conversion;
        this.inspection = inspection;
    }

    public PdfPair preview(JsonNode request) throws IOException {
        acquire();
        ConversionService.Result original = null;
        ConversionService.Result revised = null;
        boolean ready = false;
        try {
            try (WorkbookPrintSources sources = comparison.printSources(request)) {
                original = convert(sources.original);
                revised = convert(sources.revised);
            }
            ready = true;
            return new PdfPair(original, revised);
        } finally {
            if (!ready) {
                close(original);
                close(revised);
            }
            printing.release();
        }
    }

    /** 单表和双栏打印共用转换并发与 PDF 大小上限。@author WangYunL */
    ConversionService.Result previewSheet(String id, String archive, String revision, String sheet, CellRangeAddress area,
                                          WorkbookTemporaryPrintLayout layout) throws IOException {
        acquire();
        ConversionService.Result result = null;
        try {
            try (WorkbookPrintSources.Sheet source = inspection.printSource(id, archive, revision, sheet, area, layout)) {
                result = convert(source);
            }
            return result;
        } catch (IOException | RuntimeException failure) {
            close(result);
            throw failure;
        } finally {
            printing.release();
        }
    }

    private void acquire() {
        if (!printing.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "已有工作簿在生成打印页，请稍后重试");
        }
    }

    /** 多表打印沿用同一转换许可，仅在完整生成之后交付。@author WangYunL */
    void previewBatch(String id, String archive, String revision, List<WorkbookPrintBatchSources.Selection> selection, Path target)
        throws IOException {
        acquire();
        try (WorkbookPrintBatchSources sources = inspection.printBatchSources(id, archive, revision, selection)) {
            WorkbookPrintBatchPdf.write(sources, target, this);
        } finally {
            printing.release();
        }
    }

    ConversionService.Result convert(WorkbookPrintSources.Sheet source) throws IOException {
        if (source == null) {
            return null;
        }
        ConversionService.Result pdf = null;
        boolean ready = false;
        try {
            try (InputStream input = Files.newInputStream(source.path)) {
                pdf = conversion.workbookPrintPdf(source.fileName, source.title, input);
            }
            if (pdf.size() > MAX_PREVIEW_BYTES) {
                throw WorkbookComparisonResult.tooLarge("单侧打印 PDF 超过 48 MiB，请检查工作表的打印区域");
            }
            ready = true;
            return pdf;
        } finally {
            if (!ready) {
                close(pdf);
            }
        }
    }

    private static void close(ConversionService.Result result) {
        if (result != null) {
            result.close();
        }
    }

    /** 控制层写完响应后清理两个转换结果。@author WangYunL */
    public static final class PdfPair implements AutoCloseable {
        /** 原稿的打印预览结果，仅供内部处理，不写入 JSON。@author WangYunL 2026-12-23 */
        @JsonIgnore
        public final ConversionService.Result original;
        @JsonIgnore
        public final ConversionService.Result revised;

        PdfPair(ConversionService.Result original, ConversionService.Result revised) {
            this.original = original;
            this.revised = revised;
        }

        @Override
        public void close() {
            WorkbookPrintPreview.close(original);
            WorkbookPrintPreview.close(revised);
        }
    }
}
