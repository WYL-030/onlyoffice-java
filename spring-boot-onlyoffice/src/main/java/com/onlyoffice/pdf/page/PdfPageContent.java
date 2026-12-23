package com.onlyoffice.pdf.page;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.multipdf.PDFCloneUtility;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Path;

/** 复制独立页面的内容流、资源和版面信息，保留矢量内容和文字层。@author WangYunL */
public final class PdfPageContent extends PDFCloneUtility {
    private static final COSName[] PAGE_CONTENT = {
        COSName.CONTENTS, COSName.GROUP, COSName.BLEED_BOX, COSName.TRIM_BOX, COSName.ART_BOX
    };

    public PdfPageContent(PDDocument target) {
        super(target);
    }

    public static PDDocument open(Path path) {
        try {
            return Loader.loadPDF(path.toFile(), IOUtils.createTempFileOnlyStreamCache());
        } catch (InvalidPasswordException failure) {
            throw unsuitable("加密 PDF 无法整理，请先提供无密码副本");
        } catch (IOException failure) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "PDF 文件无法读取", failure);
        }
    }

    public static int requirePageCount(PDDocument pdf) {
        if (pdf.isEncrypted()) {
            throw unsuitable("加密 PDF 无法整理，请先提供无密码副本");
        }
        PDAcroForm form = pdf.getDocumentCatalog().getAcroForm(null);
        boolean hasFormFields = form != null && !form.getFields().isEmpty();
        boolean hasDynamicForm = form != null && form.hasXFA();
        if (hasFormFields || hasDynamicForm || pdf.getDocumentCatalog().getCOSObject().containsKey(COSName.PERMS)) {
            throw unsuitable("包含交互表单或数字签名的 PDF 无法整理");
        }
        if (pdf.getDocumentCatalog().getOCProperties() != null) {
            throw unsuitable("包含可选内容图层的 PDF 无法整理");
        }
        int count = pdf.getNumberOfPages();
        if (count < 1) {
            throw unsuitable("PDF 中没有可整理的页面");
        }
        return count;
    }

    /** 从白名单复制页面属性，避免链接引用原文档的其他页面。@author WangYunL */
    public PDPage copy(PDPage page, int number, int rotation) throws IOException {
        requireCopyablePage(page, number);
        PDPage result = new PDPage(page.getMediaBox());
        result.setCropBox(page.getCropBox());
        result.setRotation((page.getRotation() + rotation) % PdfPagePlan.FULL_TURN);
        result.setUserUnit(page.getUserUnit());
        if (page.getResources() != null) {
            result.getCOSObject().setItem(COSName.RESOURCES, cloneForNewDocument(page.getResources().getCOSObject()));
        }
        for (COSName key : PAGE_CONTENT) {
            if (page.getCOSObject().containsKey(key)) {
                result.getCOSObject().setItem(key, cloneForNewDocument(page.getCOSObject().getDictionaryObject(key)));
            }
        }
        return result;
    }

    /** 统一纸张和原版式复制使用相同的页面批注读取范围。@author WangYunL */
    static void requireCopyablePage(PDPage page, int number) throws IOException {
        for (PDAnnotation note : page.getAnnotations()) {
            if (!(note instanceof PDAnnotationLink) || note.getNormalAppearanceStream() != null) {
                throw unsuitable("第 " + number + " 页包含批注或表单控件，请先确认原件后调整页码范围");
            }
        }
    }

    private static ResponseStatusException unsuitable(String message) {
        return new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, message);
    }
}
