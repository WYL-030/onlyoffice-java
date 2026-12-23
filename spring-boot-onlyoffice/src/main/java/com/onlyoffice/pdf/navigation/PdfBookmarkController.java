package com.onlyoffice.pdf.navigation;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.pdf.copy.PdfCopyService;
import com.onlyoffice.pdf.page.PdfPagePlan;
import com.onlyoffice.web.DownloadResponses;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PageMode;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineNode;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import javax.servlet.http.HttpServletResponse;

/** 为所选源 PDF 创建带内部页面书签的独立附件。@author WangYunL */
@RestController
@RequestMapping("/api/pdf-bookmarks")
class PdfBookmarkController {
    private final PdfCopyService copies;

    PdfBookmarkController(PdfCopyService copies) {
        this.copies = copies;
    }

    /** 只将上传目录转换成草稿，最终成品继续由原 PDF 副本流程生成。@author WangYunL */
    @PostMapping(value = "/import-csv", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    PdfBookmarkCsv.Result importCsv(@RequestParam("file") MultipartFile file, @RequestParam("pageCount") int pageCount) throws IOException {
        return PdfBookmarkCsv.read(file, pageCount);
    }

    @PostMapping("/{id}")
    void download(@PathVariable("id") String id, @RequestBody JsonNode body, HttpServletResponse response) throws IOException {
        PdfBookmarkPlan plan = PdfBookmarkPlan.read(body);
        try (PdfCopyService.Download result = copies.create(id, plan.updatedAt, "-书签目录", (pdf, target) -> {
            apply(pdf, plan);
            pdf.save(target.toFile());
        })) {
            DownloadResponses.sendAttachment(response, result.name, MediaType.APPLICATION_PDF_VALUE, result.file);
        }
    }

    /** 复用原目录的追加模式；每条新书签只持有本文件中的目标页。@author WangYunL */
    private void apply(PDDocument pdf, PdfBookmarkPlan plan) {
        if (plan.entries.stream().anyMatch(entry -> entry.page > pdf.getNumberOfPages())) {
            throw PdfPagePlan.invalid("书签页码超出来源 PDF 的实际范围");
        }
        PDDocumentOutline outline = plan.replace ? null : pdf.getDocumentCatalog().getDocumentOutline();
        if (outline == null) {
            outline = new PDDocumentOutline();
            pdf.getDocumentCatalog().setDocumentOutline(outline);
        }
        List<PDOutlineNode> parents = new ArrayList<>();
        parents.add(outline);
        for (PdfBookmarkPlan.Entry entry : plan.entries) {
            PDOutlineItem item = new PDOutlineItem();
            item.setTitle(entry.title);
            item.setDestination(pdf.getPage(entry.page - 1));
            parents.get(entry.level - 1).addLast(item);
            if (parents.size() > entry.level) {
                parents.set(entry.level, item);
            } else {
                parents.add(item);
            }
        }
        outline.openNode();
        if (plan.openPanel) {
            pdf.getDocumentCatalog().setPageMode(PageMode.USE_OUTLINES);
        }
    }
}
