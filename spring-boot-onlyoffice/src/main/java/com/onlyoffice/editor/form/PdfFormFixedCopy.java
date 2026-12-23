package com.onlyoffice.editor.form;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget;
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm;
import org.apache.pdfbox.pdmodel.interactive.form.PDButton;
import org.apache.pdfbox.pdmodel.interactive.form.PDField;
import org.apache.pdfbox.pdmodel.interactive.form.PDTerminalField;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** 固化本人已提交表单的已保存外观，保留原始提交记录。@author WangYunL */
final class PdfFormFixedCopy {
    private PdfFormFixedCopy() {
    }

    static void write(byte[] submitted, Path target, long limit) throws IOException {
        if (submitted.length > limit) {
            throw tooLarge();
        }
        try (RandomAccessReadBuffer input = new RandomAccessReadBuffer(submitted);
             PDDocument pdf = Loader.loadPDF(input, IOUtils.createTempFileOnlyStreamCache())) {
            if (pdf.isEncrypted()) {
                throw invalid("加密表单无法生成固定版");
            }
            PDAcroForm form = pdf.getDocumentCatalog().getAcroForm(null);
            boolean hasFields = form != null && !form.getFields().isEmpty();
            boolean hasXfa = form != null && form.hasXFA();
            if (hasFields || hasXfa) {
                flatten(pdf, form);
                pdf.save(target.toFile());
            } else {
                requireNoWidgets(pdf);
                Files.write(target, submitted);
            }
        } catch (InvalidPasswordException failure) {
            throw invalid("加密表单无法生成固定版");
        } catch (IOException | IllegalArgumentException failure) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "暂时无法固化已提交表单的页面外观", failure);
        }
        if (Files.size(target) > limit) {
            throw tooLarge();
        }
    }

    private static void flatten(PDDocument pdf, PDAcroForm form) throws IOException {
        if (form.hasXFA() || !pdf.getSignatureDictionaries().isEmpty()) {
            throw invalid("当前表单含 XFA 或数字签名，请下载原提交件");
        }
        if (form.getNeedAppearances()) {
            throw invalid("原提交件的字段外观有待生成，请先核对原提交件");
        }
        for (PDField field : form.getFieldTree()) {
            requireAppearance(field);
        }
        form.flatten();
        if (!form.getFields().isEmpty()) {
            throw invalid("仍有表单字段未能固化");
        }
        requireNoWidgets(pdf);
        pdf.getDocumentCatalog().setAcroForm(null);
    }

    /** PDFBox 会跳过缺少外观流的控件，已填写的可见字段需先通过外观检查。@author WangYunL */
    private static void requireAppearance(PDField field) {
        if (!(field instanceof PDTerminalField)) {
            return;
        }
        String value = field.getValueAsString();
        boolean off = field instanceof PDButton && "Off".equals(value);
        if (value == null || value.trim().isEmpty() || off) {
            return;
        }
        for (PDAnnotationWidget widget : field.getWidgets()) {
            boolean visible = !widget.isInvisible() && !widget.isHidden();
            if (visible && widget.getNormalAppearanceStream() == null) {
                throw invalid("有已填写的字段缺少可固化的外观，请核对原提交件");
            }
        }
    }

    private static void requireNoWidgets(PDDocument pdf) throws IOException {
        for (PDPage page : pdf.getPages()) {
            if (page.getAnnotations().stream().anyMatch(PDAnnotationWidget.class::isInstance)) {
                throw invalid("仍有页面表单控件未能固化");
            }
        }
    }

    private static ResponseStatusException invalid(String reason) {
        return new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, reason);
    }

    private static ResponseStatusException tooLarge() {
        return new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "表单文件超过大小上限");
    }
}
