package com.onlyoffice.pdf.inspection;

import com.onlyoffice.pdf.copy.PdfCopyService;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;

/** 在现有工作台身份下读取 PDF 页面字体资源。@author WangYunL */
@RestController
@RequestMapping("/api/pdf-font-inspection")
class PdfFontInspectionController {
    private final PdfReadOnlyInspection inspection;

    PdfFontInspectionController(PdfReadOnlyInspection inspection) {
        this.inspection = inspection;
    }

    @GetMapping("/{id:[0-9a-f-]{36}}")
    ResponseEntity<PdfFontInventory.Report> inspect(@PathVariable("id") String id,
            @RequestParam("sourceUpdatedAt") String updatedAt) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(inspection.inspect(id, PdfCopyService.sourceVersion(updatedAt), "字体资源", (pdf, size) -> PdfFontInventory.inspect(pdf)));
    }
}
