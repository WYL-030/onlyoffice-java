package com.onlyoffice.editor.form;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onlyoffice.editor.PdfFormService;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** 按勾选顺序导出本人提交的字段记录。@author WangYunL */
@Component
class PdfFormFieldExport {
    private static final int MAX_RECORDS = 20;
    private static final Pattern RECORD_ID = Pattern.compile("[0-9a-f]{32}");
    private final PdfFormService forms;
    private final ObjectMapper json;

    PdfFormFieldExport(PdfFormService forms, ObjectMapper json) {
        this.forms = forms;
        this.json = json;
    }

    void write(JsonNode request, Path target) throws IOException {
        Set<String> selected = selection(request.path("ids"));
        try (OutputStream output = Files.newOutputStream(target);
             JsonGenerator writer = json.getFactory().createGenerator(output).useDefaultPrettyPrinter()) {
            writer.writeStartArray();
            for (String id : selected) {
                // 复用详情的账号归属校验和结构化字段读取，不接触结果 PDF。@author WangYunL
                json.writeValue(writer, forms.detail(id));
            }
            writer.writeEndArray();
        }
    }

    /** Excel 汇总沿用 JSON 导出的整批归属校验及选取顺序。@author WangYunL */
    void writeWorkbook(JsonNode request, Path target) throws IOException {
        Set<String> selected = selection(request.path("ids"));
        List<Map<String, Object>> records = new ArrayList<>(selected.size());
        for (String id : selected) {
            records.add(forms.detail(id));
        }
        PdfFormFieldWorkbook.write(records, target);
    }

    private static Set<String> selection(JsonNode ids) {
        if (!ids.isArray() || ids.isEmpty() || ids.size() > MAX_RECORDS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请勾选 1 至 " + MAX_RECORDS + " 条提交记录");
        }
        Set<String> selected = new LinkedHashSet<>();
        for (JsonNode item : ids) {
            String id = item.asText("");
            if (!item.isTextual() || !RECORD_ID.matcher(id).matches() || !selected.add(id)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "提交记录标识无效或重复");
            }
        }
        return selected;
    }
}
