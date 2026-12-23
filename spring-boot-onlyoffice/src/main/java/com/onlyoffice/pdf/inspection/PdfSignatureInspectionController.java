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

/** 返回阅读器已打开版本对应的签名字段及结构信息。@author WangYunL */
@RestController
@RequestMapping("/api/pdf-signature-inspection")
class PdfSignatureInspectionController {
    private final PdfReadOnlyInspection inspection;

    PdfSignatureInspectionController(PdfReadOnlyInspection inspection) {
        this.inspection = inspection;
    }

    @GetMapping("/{id:[0-9a-f-]{36}}")
    ResponseEntity<PdfSignatureInventory.Report> inspect(@PathVariable("id") String id,
            @RequestParam("sourceUpdatedAt") String updatedAt) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(inspection.inspect(id,
            PdfCopyService.sourceVersion(updatedAt), "签名信息", PdfSignatureInventory::inspect));
    }
}
