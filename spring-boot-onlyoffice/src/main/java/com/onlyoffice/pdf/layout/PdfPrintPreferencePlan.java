package com.onlyoffice.pdf.layout;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.pdf.copy.PdfCopyService;

import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSBoolean;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 将经校验的打印首选项转换为 PDF 目录字典值。@author WangYunL */
final class PdfPrintPreferencePlan {
    private static final int MAX_RANGE_LENGTH = 512;
    private static final int MAX_SEGMENTS = 50;
    private static final int MAX_COPIES = 5;
    private static final Pattern SEGMENT = Pattern.compile("([1-9][0-9]{0,8})(?:\\s*-\\s*([1-9][0-9]{0,8}))?");
    final Instant version;
    private final JsonNode changes;

    private PdfPrintPreferencePlan(Instant version, JsonNode changes) {
        this.version = version;
        this.changes = changes;
    }

    static PdfPrintPreferencePlan read(JsonNode request) {
        Instant version = PdfCopyService.sourceVersion(request.path("sourceUpdatedAt").asText());
        JsonNode changes = request.path("changes");
        if (!changes.isObject() || changes.isEmpty() || changes.size() > Field.values().length) {
            throw invalid("请选择要修改的打印设置");
        }
        return new PdfPrintPreferencePlan(version, changes);
    }

    Map<COSName, COSBase> updates(int pages) {
        Map<COSName, COSBase> result = new LinkedHashMap<>(Field.values().length);
        Iterator<Map.Entry<String, JsonNode>> fields = changes.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> entry = fields.next();
            Field field = Field.fromKey(entry.getKey());
            JsonNode value = entry.getValue();
            result.put(field.name, value.isNull() ? null : value(field, value, pages));
        }
        return result;
    }

    private static COSBase value(Field field, JsonNode node, int pages) {
        switch (field) {
            case SCALING:
            case DUPLEX:
                String setting = node.asText("");
                if (node.isTextual() && field.allows(setting)) {
                    return COSName.getPDFName(setting);
                }
                break;
            case TRAY:
                if (node.isBoolean()) {
                    return COSBoolean.getBoolean(node.booleanValue());
                }
                break;
            case COPIES:
                if (node.isIntegralNumber() && node.canConvertToInt() && validCopies(node.intValue())) {
                    return COSInteger.get(node.intValue());
                }
                break;
            case RANGE:
                if (node.isTextual()) {
                    return range(node.textValue(), pages);
                }
                break;
            default:
                break;
        }
        throw invalid("打印设置值无效");
    }

    /** 默认份数省略目录键，明确写入的份数使用 PDF 规范范围。@author WangYunL */
    static boolean validCopies(long copies) {
        return copies >= 2 && copies <= MAX_COPIES;
    }

    private static COSArray range(String input, int pages) {
        if (input.length() > MAX_RANGE_LENGTH) {
            throw invalidRange();
        }
        String[] segments = input.split("[,，]", -1);
        if (segments.length > MAX_SEGMENTS) {
            throw invalidRange();
        }
        COSArray result = new COSArray();
        int previous = 0;
        for (String segment : segments) {
            Matcher match = SEGMENT.matcher(segment.trim());
            if (!match.matches()) {
                throw invalidRange();
            }
            int first = Integer.parseInt(match.group(1));
            int last = match.group(2) == null ? first : Integer.parseInt(match.group(2));
            if (first <= previous || last < first || last > pages) {
                throw invalidRange();
            }
            result.add(COSInteger.get(first));
            result.add(COSInteger.get(last));
            previous = last;
        }
        return result;
    }

    private static ResponseStatusException invalidRange() {
        return invalid("请输入按页码升序且不重叠的页段，例如 1-3,5，页码不能超过总页数");
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    /** 目录键与开放编辑的打印选项一一对应。@author WangYunL */
    enum Field {
        /** 打印缩放。 */
        SCALING("scaling", "PrintScaling", "None", "AppDefault"),
        /** 打印单双面及翻页边。 */
        DUPLEX("duplex", "Duplex", "Simplex", "DuplexFlipShortEdge", "DuplexFlipLongEdge"),
        /** 根据 PDF 页面尺寸选择纸盒。 */
        TRAY("tray", "PickTrayByPDFSize"),
        /** 默认打印份数。 */
        COPIES("copies", "NumCopies"),
        /** 打印对话框默认预选的物理页段。 */
        RANGE("range", "PrintPageRange");

        final String key;
        final COSName name;
        private final String[] options;

        Field(String key, String name, String... options) {
            this.key = key;
            this.name = COSName.getPDFName(name);
            this.options = options;
        }

        boolean allows(String value) {
            for (String option : options) {
                if (option.equals(value)) {
                    return true;
                }
            }
            return false;
        }

        private static Field fromKey(String key) {
            for (Field field : values()) {
                if (field.key.equals(key)) {
                    return field;
                }
            }
            throw invalid("存在无法修改的打印设置");
        }
    }
}
