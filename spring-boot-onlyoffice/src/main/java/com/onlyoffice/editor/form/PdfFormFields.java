package com.onlyoffice.editor.form;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.apache.pdfbox.pdmodel.interactive.form.PDButton;
import org.apache.pdfbox.pdmodel.interactive.form.PDCheckBox;
import org.apache.pdfbox.pdmodel.interactive.form.PDChoice;
import org.apache.pdfbox.pdmodel.interactive.form.PDComboBox;
import org.apache.pdfbox.pdmodel.interactive.form.PDField;
import org.apache.pdfbox.pdmodel.interactive.form.PDRadioButton;
import org.apache.pdfbox.pdmodel.interactive.form.PDTextField;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** 按原模板字段描述与校验通用 AcroForm 的填写值。@author WangYunL */
public final class PdfFormFields {
    private static final String TEXT = "text";
    private static final String CHECK = "checkbox";
    private static final String CHOICE = "choice";
    private static final String MULTIPLE = "multiple";
    private static final String VALUE = "value";
    private static final String OPTIONS = "options";
    private static final String OFF = "Off";

    private PdfFormFields() {
    }

    public static boolean supported(PDField field) {
        return !field.isReadOnly() && (field instanceof PDTextField || field instanceof PDCheckBox
            || field instanceof PDChoice || field instanceof PDRadioButton);
    }

    public static ObjectNode describe(PDField field) {
        String name = field.getFullyQualifiedName();
        String label = field.getAlternateFieldName();
        ObjectNode result = JsonNodeFactory.instance.objectNode()
            .put("key", name).put("label", label == null || label.isEmpty() ? name : label).put("required", field.isRequired());
        if (field instanceof PDTextField) {
            PDTextField text = (PDTextField) field;
            return result.put("type", TEXT).put("multiline", text.isMultiline()).put("maxLength", text.getMaxLen())
                .put(VALUE, text.getValue());
        }
        if (field instanceof PDCheckBox) {
            return result.put("type", CHECK).put(VALUE, ((PDCheckBox) field).isChecked());
        }
        result.put("type", CHOICE);
        if (field instanceof PDChoice) {
            PDChoice choice = (PDChoice) field;
            addOptions(result.putArray(OPTIONS), choice.getOptionsExportValues(), choice.getOptionsDisplayValues());
            result.put(MULTIPLE, choice.isMultiSelect());
            result.put("editable", choice instanceof PDComboBox && ((PDComboBox) choice).isEdit());
            List<String> current = choice.getValue();
            if (choice.isMultiSelect()) {
                ArrayNode values = result.putArray(VALUE);
                current.forEach(values::add);
            } else {
                result.put(VALUE, current.isEmpty() ? "" : current.get(0));
            }
        } else {
            PDButton button = (PDButton) field;
            addOptions(result.putArray(OPTIONS), options(button), java.util.Collections.emptyList());
            result.put(VALUE, OFF.equals(button.getValue()) ? "" : button.getValue());
        }
        return result;
    }

    /** 文本长度、必填状态和选项取值以原始 PDF 定义为准。@author WangYunL */
    public static void apply(PDField field, JsonNode proposed) throws IOException {
        if (field instanceof PDCheckBox) {
            PDCheckBox check = (PDCheckBox) field;
            boolean requiredUnchecked = field.isRequired() && !proposed.asBoolean();
            if (!proposed.isBoolean() || requiredUnchecked) {
                throw invalid(field);
            }
            if (proposed.asBoolean()) {
                check.check();
            } else {
                check.unCheck();
            }
            return;
        }
        if (field instanceof PDChoice && ((PDChoice) field).isMultiSelect()) {
            PDChoice choice = (PDChoice) field;
            boolean requiredEmpty = field.isRequired() && proposed.isEmpty();
            if (!proposed.isArray() || requiredEmpty) {
                throw invalid(field);
            }
            List<String> values = new ArrayList<>(proposed.size());
            for (JsonNode item : proposed) {
                if (!item.isTextual() || !choice.getOptionsExportValues().contains(item.textValue())) {
                    throw invalid(field);
                }
                values.add(item.textValue());
            }
            choice.setValue(values);
            return;
        }
        boolean requiredEmpty = field.isRequired() && proposed.asText().trim().isEmpty();
        if (!proposed.isTextual() || requiredEmpty) {
            throw invalid(field);
        }
        String value = proposed.textValue();
        if (field instanceof PDTextField) {
            int maximum = ((PDTextField) field).getMaxLen();
            if (maximum > 0 && value.length() > maximum) {
                throw invalid(field);
            }
        }
        if (field instanceof PDChoice && !value.isEmpty()) {
            boolean editable = field instanceof PDComboBox && ((PDComboBox) field).isEdit();
            if (!editable && !((PDChoice) field).getOptionsExportValues().contains(value)) {
                throw invalid(field);
            }
        }
        if (field instanceof PDRadioButton) {
            if (!value.isEmpty() && !options((PDButton) field).contains(value)) {
                throw invalid(field);
            }
            value = value.isEmpty() ? OFF : value;
        }
        field.setValue(value);
    }

    private static List<String> options(PDButton button) {
        List<String> exports = button.getExportValues();
        return exports.isEmpty() ? new ArrayList<>(button.getOnValues()) : exports;
    }

    private static void addOptions(ArrayNode output, List<String> exports, List<String> labels) {
        for (int index = 0; index < exports.size(); index++) {
            String value = exports.get(index);
            output.addObject().put(VALUE, value).put("label", index < labels.size() ? labels.get(index) : value);
        }
    }

    private static ResponseStatusException invalid(PDField field) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "请核对字段「" + field.getFullyQualifiedName() + "」的填写值");
    }
}
