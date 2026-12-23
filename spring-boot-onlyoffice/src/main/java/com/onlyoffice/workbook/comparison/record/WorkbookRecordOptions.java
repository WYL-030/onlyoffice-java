package com.onlyoffice.workbook.comparison.record;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.storage.DocumentDigest;

import org.apache.poi.ss.SpreadsheetVersion;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** 独立校验记录匹配设置，每侧可使用不同的工作表与数据范围。@author WangYunL */
public final class WorkbookRecordOptions {
    static final int MAX_FIELD_NAME = 160;
    private static final int MAX_SHEET_NAME = 31;
    private static final int MAX_KEYS = 3;
    private static final int MAX_COMPARE_FIELDS = 512;
    private static final int MAX_ROW = SpreadsheetVersion.EXCEL2007.getMaxRows();
    final Range original;
    final Range revised;
    final List<String> keys;
    final boolean ignoreKeyCase;
    final boolean matchNumericText;
    final Set<String> compareFields;

    private WorkbookRecordOptions(Range original, Range revised, List<String> keys, boolean ignoreKeyCase,
                                  boolean matchNumericText, Set<String> compareFields) {
        this.original = original;
        this.revised = revised;
        this.keys = keys;
        this.ignoreKeyCase = ignoreKeyCase;
        this.matchNumericText = matchNumericText;
        this.compareFields = compareFields;
    }

    public static WorkbookRecordOptions inspect(JsonNode request) {
        return new WorkbookRecordOptions(range(request.path("original"), false), range(request.path("revised"), false),
            Collections.emptyList(), false, false, Collections.emptySet());
    }

    public static WorkbookRecordOptions compare(JsonNode request) {
        JsonNode fields = request.path("keyFields");
        if (!fields.isArray() || fields.size() < 1 || fields.size() > MAX_KEYS) {
            throw invalid("请选择 1 至 3 个编号列");
        }
        List<String> keys = new ArrayList<>(fields.size());
        for (JsonNode field : fields) {
            String name = field.isTextual() ? field.textValue() : "";
            if (name.isEmpty() || name.length() > MAX_FIELD_NAME || keys.contains(name)) {
                throw invalid("编号列无效或重复");
            }
            keys.add(name);
        }
        return new WorkbookRecordOptions(range(request.path("original"), true), range(request.path("revised"), true),
            keys, readFlag(request, "ignoreKeyCase", "忽略英文字母大小写"),
            readFlag(request, "matchNumericText", "值相同的文本和数值编号参与匹配"), readCompareFields(request.path("compareFields")));
    }

    private static boolean readFlag(JsonNode request, String key, String label) {
        JsonNode flag = request.path(key);
        if (!flag.isMissingNode() && !flag.isBoolean()) {
            throw invalid(label + "选项必须为布尔值");
        }
        return flag.asBoolean(false);
    }

    /** 未提供字段范围时继续比较所有字段，提供时要求名称唯一且至少一项。@author WangYunL */
    private static Set<String> readCompareFields(JsonNode fields) {
        if (fields.isMissingNode()) {
            return Collections.emptySet();
        }
        if (!fields.isArray() || fields.isEmpty() || fields.size() > MAX_COMPARE_FIELDS) {
            throw invalid("请选择至少一个、最多 512 个比较字段");
        }
        Set<String> selected = new LinkedHashSet<>();
        for (JsonNode field : fields) {
            if (!field.isTextual() || field.textValue().isEmpty() || field.textValue().length() > MAX_FIELD_NAME || !selected.add(field.textValue())) {
                throw invalid("比较字段无效或重复");
            }
        }
        return selected;
    }

    boolean includesField(String field) {
        return compareFields.isEmpty() || compareFields.contains(field);
    }

    /** 结束行默认值和显式配置一致时绑定同一比较范围。@author WangYunL */
    public String revisionScope() {
        StringBuilder value = new StringBuilder(original.revisionScope()).append('\n').append(revised.revisionScope());
        for (String key : keys) {
            value.append('\n').append(DocumentDigest.sha256(key));
        }
        // 默认规则沿用原版本签名，新规则有独立签名。@author WangYunL
        if (ignoreKeyCase) {
            value.append("\nignore-ascii-key-case");
        }
        if (matchNumericText) {
            value.append("\nmatch-numeric-text");
        }
        if (!compareFields.isEmpty()) {
            value.append("\ncompare-fields");
            compareFields.stream().sorted().forEach(field -> value.append('\n').append(DocumentDigest.sha256(field)));
        }
        return value.toString();
    }

    /** 跨类型匹配使用已有的数值原值字符串，不将文本转换成数值。@author WangYunL */
    String identityKey(String type, String value) {
        String normalized = identityValue(value);
        return matchNumericText ? normalized : type + ':' + normalized;
    }

    /** 只规范编号中的英文字母，保留其他文字、类型及原显示值。@author WangYunL */
    private String identityValue(String value) {
        if (!ignoreKeyCase) {
            return value;
        }
        StringBuilder normalized = new StringBuilder(value.length());
        for (int index = 0; index < value.length(); index++) {
            char letter = value.charAt(index);
            normalized.append(letter >= 'A' && letter <= 'Z' ? Character.toLowerCase(letter) : letter);
        }
        return normalized.toString();
    }

    private static Range range(JsonNode request, boolean required) {
        String sheet = request.path("sheet").asText("");
        boolean missing = required && sheet.isEmpty();
        if (sheet.length() > MAX_SHEET_NAME || missing) {
            throw invalid("请选择两侧的工作表");
        }
        int header = row(request.path("headerRow"), 1);
        int last = row(request.path("lastRow"), MAX_ROW);
        if (last <= header) {
            throw invalid("结束行应大于表头行");
        }
        return new Range(sheet, header, last);
    }

    private static int row(JsonNode number, int defaultValue) {
        if (number.isMissingNode() || number.isNull()) {
            return defaultValue;
        }
        if (!number.isIntegralNumber() || !number.canConvertToInt()) {
            throw invalid("行号必须为整数");
        }
        int value = number.intValue();
        if (value < 1 || value > MAX_ROW) {
            throw invalid("行号超出 Excel 范围");
        }
        return value;
    }

    private static ResponseStatusException invalid(String text) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, text);
    }

    /** 保留用户看到的 1 起始行号，实际访问工作表时再转换。@author WangYunL */
    static final class Range {
        final String sheet;
        final int header;
        final int last;

        Range(String sheet, int header, int last) {
            this.sheet = sheet;
            this.header = header;
            this.last = last;
        }

        String revisionScope() {
            return DocumentDigest.sha256(sheet) + ':' + header + ':' + last;
        }
    }
}
