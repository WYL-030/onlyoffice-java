package com.onlyoffice.presentation.handout;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.report.ReportDocumentAccess;
import com.onlyoffice.security.SessionIdentity;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import javax.servlet.http.HttpServletResponse;

/**
 * 按用户选择的格式导出其有权读取的幻灯片讲义或提纲。
 * @author WangYunL
 * @since 2026-12-19
 */
@RestController
@RequestMapping("/api/onlyoffice/conversion")
class PresentationHandoutController {
    private static final String PDF_OUTPUT = "pdf";
    private static final String MARKDOWN_OUTPUT = "markdown";
    private static final String WORD_OUTPUT = "docx";
    private final LocalDocumentStore store;
    private final ReportDocumentAccess reports;
    private final PresentationHandoutService handouts;
    private final PresentationHandoutArchive archives;

    /**
     * 注入文件读取权限及单份、批量讲义服务。
     * @param store 本地文件库
     * @param reports 报告文件读取授权
     * @param handouts 单份讲义导出服务
     * @param archives 已有批量讲义归档服务
     * @author WangYunL
     * @since 2026-12-19
     */
    PresentationHandoutController(LocalDocumentStore store, ReportDocumentAccess reports, PresentationHandoutService handouts,
                                  PresentationHandoutArchive archives) {
        this.store = store;
        this.reports = reports;
        this.handouts = handouts;
        this.archives = archives;
    }

    /**
     * 交付当前批次的讲义和检查清单。
     * @param options 批次与检查设置
     * @param response 写入归档附件的响应
     * @throws IOException 读取来源或传输成品失败
     * @author WangYunL
     * @since 2026-12-19
     */
    @PostMapping("/presentation-handout-batch")
    void archive(@RequestBody JsonNode options, HttpServletResponse response) throws IOException {
        archives.download(PresentationHandoutArchiveRequest.read(options), response);
    }

    /**
     * 检查来源权限和版式后，按所选格式交付附件。
     * @param id 原始 PPTX 文件标识
     * @param output 输出格式，缺省沿用 PDF
     * @param options 版式、纸张、页码和版本约束
     * @param response 写入成品的响应
     * @throws IOException 读取或导出失败
     * @author WangYunL
     * @since 2026-12-19
     */
    @PostMapping("/{id:[0-9a-f-]{36}}/presentation-handout")
    void export(@PathVariable("id") String id, @RequestParam(value = "output", defaultValue = PDF_OUTPUT) String output,
                @RequestBody JsonNode options, HttpServletResponse response) throws IOException {
        LocalDocumentStore.Document file = store.require(id);
        SessionIdentity.requireRead(reports, id, file.isInternal());
        if (file.format() != DocumentFormat.PPTX) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "幻灯片讲义支持 PPTX 文件");
        }
        PresentationHandoutRequest request = PresentationHandoutRequest.read(options);
        if (PDF_OUTPUT.equals(output)) {
            handouts.export(file, request, response);
        } else if (WORD_OUTPUT.equals(output)) {
            handouts.exportWord(file, request, response);
        } else if (MARKDOWN_OUTPUT.equals(output) && request.outline) {
            handouts.exportMarkdown(file, request, response);
        } else {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Markdown 下载仅支持文字提纲版式");
        }
    }
}
