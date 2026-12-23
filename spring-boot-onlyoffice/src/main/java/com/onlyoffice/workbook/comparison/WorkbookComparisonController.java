package com.onlyoffice.workbook.comparison;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.conversion.ConversionService;
import com.onlyoffice.web.DownloadResponses;
import com.onlyoffice.workbook.comparison.export.WorkbookDifferenceXlsx;
import com.onlyoffice.workbook.print.WorkbookPrintPreview;

import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.servlet.http.HttpServletResponse;

/** 比较当前账号可读取的两份已保存 XLSX 工作簿。@author WangYunL */
@RestController
@RequestMapping("/api/documents/compare-workbooks")
class WorkbookComparisonController {
    private final WorkbookComparisonService comparison;
    private final WorkbookPrintPreview printPreview;

    WorkbookComparisonController(WorkbookComparisonService comparison, WorkbookPrintPreview printPreview) {
        this.comparison = comparison;
        this.printPreview = printPreview;
    }

    @PostMapping
    WorkbookComparisonResult compare(@RequestBody JsonNode request) throws IOException {
        return comparison.compare(request);
    }

    /** 差异超过预算时也可读取工作表名称并调整配对。@author WangYunL */
    @PostMapping("/sheet-options")
    Map<String, List<String>> sheetOptions(@RequestBody JsonNode request) throws IOException {
        return comparison.sheetOptions(request);
    }

    /** 只提供供用户确认的异名配对候选。@author WangYunL */
    @PostMapping("/sheet-pair-suggestions")
    List<Map<String, String>> sheetPairSuggestions(@RequestBody JsonNode request) throws IOException {
        return comparison.sheetPairSuggestions(request);
    }

    /** 获取两侧的工作表及指定表头列，使用与执行比较相同的读取授权。@author WangYunL */
    @PostMapping("/record-fields")
    Map<String, Object> recordFields(@RequestBody JsonNode request) throws IOException {
        return comparison.recordFields(request);
    }

    /** 读取当前范围的编号可用性和问题位置。@author WangYunL */
    @PostMapping("/record-check")
    Map<String, Object> checkRecords(@RequestBody JsonNode request) throws IOException {
        return comparison.checkRecords(request);
    }

    /** 清单完整生成后作为附件发送，响应结束后释放临时文件。@author WangYunL */
    @PostMapping("/record-check/export")
    void exportRecordCheck(@RequestBody JsonNode request, HttpServletResponse response) throws IOException {
        Path output = Files.createTempFile("office-workbook-record-check-", ".csv");
        try {
            comparison.exportRecordCheck(request, output);
            DownloadResponses.sendAttachment(response, "编号检查问题清单.csv", "text/csv;charset=UTF-8", output);
        } finally {
            Files.deleteIfExists(output);
        }
    }

    /** 在原有表格查看器中打开编号问题的来源侧。@author WangYunL */
    @PostMapping("/record-check/preview")
    Map<String, Object> previewRecordCheck(@RequestBody JsonNode request) throws IOException {
        return comparison.previewRecordCheck(request);
    }

    /** 给当前比较的一对原始工作簿建立只读查看器。@author WangYunL */
    @PostMapping("/preview")
    Map<String, Object> preview(@RequestBody JsonNode request) throws IOException {
        return comparison.preview(request);
    }

    /** 同一比较版的两侧打印 PDF 完整生成后，在一个响应内流式发送。@author WangYunL */
    @PostMapping("/print-preview")
    void printPreview(@RequestBody JsonNode request, HttpServletResponse response) throws IOException {
        try (WorkbookPrintPreview.PdfPair pair = printPreview.preview(request)) {
            String boundary = "office-print-" + UUID.randomUUID();
            response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
            response.setContentType("multipart/form-data; boundary=" + boundary);
            OutputStream output = response.getOutputStream();
            printPart(output, boundary, "original", pair.original);
            printPart(output, boundary, "revised", pair.revised);
            output.write(("--" + boundary + "--\r\n").getBytes(StandardCharsets.US_ASCII));
        }
    }

    private static void printPart(OutputStream output, String boundary, String side, ConversionService.Result pdf)
        throws IOException {
        if (pdf != null) {
            String header = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + side
                + "\"; filename=\"" + side + ".pdf\"\r\nContent-Type: application/pdf\r\n\r\n";
            output.write(header.getBytes(StandardCharsets.US_ASCII));
            pdf.copyTo(output);
            output.write("\r\n".getBytes(StandardCharsets.US_ASCII));
        }
    }

    /** 附件完整生成后才发送，并在结束或连接中断时清理暂存。@author WangYunL */
    @PostMapping("/marked-pair")
    void markedPair(@RequestBody JsonNode request, HttpServletResponse response) throws IOException {
        Path archive = Files.createTempFile("office-workbook-marks-", ".zip");
        try {
            comparison.markedArchive(request, archive);
            WorkbookMarkedPairArchive.send(archive, response);
        } finally {
            Files.deleteIfExists(archive);
        }
    }

    /** 在发送前完成工作簿写出，发生错误或连接中断时也释放文件。@author WangYunL */
    @PostMapping("/difference-workbook")
    void differenceWorkbook(@RequestBody JsonNode request, HttpServletResponse response) throws IOException {
        Path output = Files.createTempFile("office-workbook-differences-", ".xlsx");
        try {
            String revised = comparison.differenceWorkbook(request, output);
            String stem = revised.substring(0, revised.lastIndexOf('.'));
            DownloadResponses.sendAttachment(response, stem + "-差异核对表.xlsx", WorkbookDifferenceXlsx.MEDIA_TYPE, output);
        } finally {
            Files.deleteIfExists(output);
        }
    }
}
