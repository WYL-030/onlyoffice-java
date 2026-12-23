package com.onlyoffice.editor;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.onlyoffice.editor.form.PdfFormFields;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm;
import org.apache.pdfbox.pdmodel.interactive.form.PDCheckBox;
import org.apache.pdfbox.pdmodel.interactive.form.PDField;
import org.apache.pdfbox.pdmodel.interactive.form.PDSignatureField;
import org.apache.pdfbox.pdmodel.interactive.form.PDTerminalField;
import org.apache.pdfbox.pdmodel.interactive.form.PDVariableText;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 检查 AcroForm 在实际快照中的字段，并核验提交结果是否为 PDF。@author WangYunL */
public final class PdfFormDocument {
    private static final Pattern TEXT_FONT = Pattern.compile("/[^\\s]+\\s+([0-9.+-]+)\\s+Tf");
    private PdfFormDocument() {
    }

    public static ObjectNode inspect(Path path) {
        try (PDDocument pdf = Loader.loadPDF(path.toFile())) {
            PDAcroForm form = pdf.getDocumentCatalog().getAcroForm(null);
            ObjectNode result = JsonNodeFactory.instance.objectNode();
            // 原生 PDF 的 MetaOForm 记录用于 Document Server 判断原生工具栏。@author WangYunL
            result.put("nativeForm", !pdf.getDocument().getObjectsByType(COSName.getPDFName("MetaOForm")).isEmpty());
            ArrayNode fields = result.putArray("fields");
            if (form != null && !pdf.isEncrypted()) {
                for (PDField field : form.getFieldTree()) {
                    if (PdfFormFields.supported(field)) {
                        fields.add(PdfFormFields.describe(field));
                    }
                }
            }
            if (!fields.isEmpty()) {
                return result;
            }
        } catch (IOException failure) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "该 PDF 无法读取或需要密码", failure);
        }
        throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "这份 PDF 没有可填写的表单字段");
    }

    /** 通用 PDF 的填写值只应用到后端快照中的字段。@author WangYunL */
    static ArrayNode fill(Path source, Path target, JsonNode values, Path fallbackFont, boolean flatten) throws IOException {
        if (!values.isObject()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请提交表单填写值");
        }
        try (PDDocument pdf = Loader.loadPDF(source.toFile())) {
            PDAcroForm form = pdf.getDocumentCatalog().getAcroForm(null);
            form.setNeedAppearances(false);
            Set<String> supported = new HashSet<>();
            ArrayNode filled = JsonNodeFactory.instance.arrayNode();
            COSName fallbackResource = null;
            PDType0Font embedded = null;
            for (PDField field : form.getFieldTree()) {
                if (PdfFormFields.supported(field)) {
                    String key = field.getFullyQualifiedName();
                    supported.add(key);
                    JsonNode value = values.get(key);
                    if (value == null) {
                        value = PdfFormFields.describe(field).path("value");
                    }
                    try {
                        PdfFormFields.apply(field, value);
                    } catch (IllegalArgumentException missingGlyph) {
                        if (!(field instanceof PDVariableText) || fallbackFont == null) {
                            throw missingGlyph;
                        }
                        if (fallbackResource == null) {
                            embedded = PDType0Font.load(pdf, fallbackFont.toFile());
                            fallbackResource = addFallbackFont(form, embedded);
                        }
                        prepareAppearance((PDVariableText) field, fallbackResource, embedded, value);
                        PdfFormFields.apply(field, value);
                    }
                    filled.addObject().put("key", key).set("value", value);
                }
            }
            Iterator<String> names = values.fieldNames();
            while (names.hasNext()) {
                if (!supported.contains(names.next())) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "提交包含原表单中不可填写的字段");
                }
            }
            if (flatten) {
                form.flatten();
            }
            if (embedded != null && embedded.willBeSubset()) {
                embedded.subset();
            }
            pdf.save(target.toFile());
            return filled;
        } catch (IllegalArgumentException failure) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "当前 PDF 的字段字体或取值不支持所填内容", failure);
        }
    }

    /** 模板字体无法绘制填写值时，为该字段嵌入本机字体。@author WangYunL */
    private static COSName addFallbackFont(PDAcroForm form, PDType0Font font) {
        PDResources resources = form.getDefaultResources();
        if (resources == null) {
            resources = new PDResources();
            form.setDefaultResources(resources);
        }
        return resources.add(font);
    }

    private static void prepareAppearance(PDVariableText field, COSName resource, PDType0Font font, JsonNode value) {
        String fontName = "/" + resource.getName();
        String original = field.getDefaultAppearance();
        Matcher matcher = TEXT_FONT.matcher(original == null ? "" : original);
        field.setDefaultAppearance(matcher.find() ? matcher.replaceFirst(fontName + " $1 Tf") : fontName + " 0 Tf 0 g");
        if (value.isArray()) {
            for (JsonNode item : value) {
                addGlyphs(font, item.asText());
            }
        } else {
            addGlyphs(font, value.asText());
        }
    }

    private static void addGlyphs(PDType0Font font, String text) {
        text.codePoints().filter(code -> !Character.isISOControl(code)).forEach(font::addToSubset);
    }

    /** 原生回调字段按模板中可填写的 AcroForm 名称对齐。@author WangYunL */
    static ObjectNode nativeValues(Path path, JsonNode fields) throws IOException {
        ObjectNode values = JsonNodeFactory.instance.objectNode();
        try (PDDocument pdf = Loader.loadPDF(path.toFile())) {
            PDAcroForm form = pdf.getDocumentCatalog().getAcroForm(null);
            for (JsonNode item : fields) {
                String key = item.path("key").asText();
                PDField field = form == null ? null : form.getField(key);
                if (field == null || !PdfFormFields.supported(field)) {
                    continue;
                }
                JsonNode raw = item.path("value");
                if (field instanceof PDCheckBox && !raw.isBoolean()) {
                    values.put(key, ((PDCheckBox) field).getOnValue().equals(raw.asText()) || "true".equalsIgnoreCase(raw.asText()));
                } else {
                    values.set(key, raw);
                }
            }
        }
        return values;
    }

    /** 部署未返回单独字段文件时，使用提交 PDF 自带的字段。@author WangYunL */
    static ArrayNode readFields(Path path, boolean includeValues) throws IOException {
        ArrayNode values = JsonNodeFactory.instance.arrayNode();
        try (PDDocument pdf = Loader.loadPDF(path.toFile())) {
            PDAcroForm form = pdf.getDocumentCatalog().getAcroForm(null);
            if (includeValues && form != null) {
                for (PDField field : form.getFieldTree()) {
                    if (dataField(field)) {
                        values.addObject().put("key", field.getFullyQualifiedName()).put("value", field.getValueAsString());
                    }
                }
            }
        }
        return values;
    }

    private static boolean dataField(PDField field) {
        return field instanceof PDTerminalField && !(field instanceof PDSignatureField);
    }
}
