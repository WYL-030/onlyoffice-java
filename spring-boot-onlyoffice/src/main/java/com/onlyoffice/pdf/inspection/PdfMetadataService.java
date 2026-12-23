package com.onlyoffice.pdf.inspection;

import com.onlyoffice.pdf.copy.PdfCopyService;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentInformation;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;

/** 仅清理 PDF 文档级的信息字典和 XMP，以完整另存生成副本。@author WangYunL */
@Service
final class PdfMetadataService {
    private final PdfCopyService copies;

    PdfMetadataService(PdfCopyService copies) {
        this.copies = copies;
    }

    PdfCopyService.Download clean(String id, Instant updatedAt) throws IOException {
        return copies.create(id, updatedAt, "-属性清理", this::rewrite);
    }

    /** 从同一授权快照完整另存，只在副本写入本次填写的发布属性。@author WangYunL */
    PdfCopyService.Download publication(String id, Instant updatedAt, PdfPublicationProperties properties) throws IOException {
        return copies.create(id, updatedAt, "-发布属性", (pdf, target) -> writePublication(pdf, target, properties));
    }

    private void writePublication(PDDocument pdf, Path target, PdfPublicationProperties properties) throws IOException {
        pdf.setDocumentInformation(new PDDocumentInformation(properties.dictionary()));
        pdf.getDocumentCatalog().setMetadata(null);
        pdf.save(target.toFile());
        try (PDDocument written = Loader.loadPDF(target.toFile(), IOUtils.createTempFileOnlyStreamCache())) {
            if (written.getDocumentCatalog().getMetadata() != null || !properties.matches(written.getDocumentInformation().getCOSObject())) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "PDF 发布属性检查未通过");
            }
        }
    }

    private void rewrite(PDDocument pdf, Path target) throws IOException {
        pdf.getDocument().getTrailer().removeItem(COSName.INFO);
        pdf.getDocumentCatalog().setMetadata(null);
        pdf.save(target.toFile());
        try (PDDocument written = Loader.loadPDF(target.toFile(), IOUtils.createTempFileOnlyStreamCache())) {
            if (written.getDocument().getTrailer().containsKey(COSName.INFO) || written.getDocumentCatalog().getMetadata() != null) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "PDF 文档属性清理检查未通过");
            }
        }
    }
}
