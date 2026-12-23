package com.onlyoffice.editor.form;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onlyoffice.editor.PdfFormDocument;
import com.onlyoffice.editor.PdfFormService;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;

/**
 * 按原模板公开的可填写字段校验草稿，仅将必填检查留到正式提交。
 *
 * @author WangYunL
 * @since 2026-12-19
 */
final class PdfFormDraftValues {
    private static final String CHECKBOX = "checkbox";
    private static final String TEXT = "text";
    private static final String CHOICE = "choice";
    private static final String MULTIPLE = "multiple";
    private static final String EDITABLE = "editable";

    /**
     * 仅提供参数校验方法。
     *
     * @author WangYunL
     * @since 2026-12-19
     */
    private PdfFormDraftValues() {
    }

    /**
     * 要求客户端明确传入读取过的轮次，首次保存允许空字符串。
     *
     * @param request 请求正文
     * @param allowNew 是否允许首次创建
     * @return 待匹配的草稿轮次
     * @author WangYunL
     * @since 2026-12-19
     */
    static String revision(JsonNode request, boolean allowNew) {
        String value = request.path("revision").textValue();
        boolean missingRevision = !allowNew && "".equals(value);
        if (value == null || missingRevision) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请提供草稿轮次");
        }
        return value;
    }

    /**
     * 核查字段范围、数据类型及序列化后的 UTF-8 字节总量。缺失字段沿用模板默认值。
     *
     * @param snapshot 已授权填写会话的表单快照
     * @param values 按原始字段键提交的值对象
     * @param json 工作台统一 JSON 读写器
     * @return 可持久化的完整草稿 JSON
     * @throws IOException 序列化失败
     * @author WangYunL
     * @since 2026-12-19
     */
    static String checked(Path snapshot, JsonNode values, ObjectMapper json) throws IOException {
        if (!values.isObject()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请提供表单草稿填写值");
        }
        byte[] encoded = json.writeValueAsBytes(values);
        if (encoded.length > PdfFormService.MAX_FIELD_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "表单草稿填写值最多 1 MiB");
        }
        JsonNode fields = PdfFormDocument.inspect(snapshot).path("fields");
        Set<String> supported = new HashSet<>(fields.size());
        for (JsonNode field : fields) {
            String key = field.path("key").asText();
            supported.add(key);
            JsonNode value = values.get(key);
            if (value != null && !valid(field, value)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请核对字段「" + field.path("label").asText() + "」的草稿值");
            }
        }
        Iterator<String> keys = values.fieldNames();
        while (keys.hasNext()) {
            if (!supported.contains(keys.next())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "草稿包含原表单中不可填写的字段");
            }
        }
        return new String(encoded, StandardCharsets.UTF_8);
    }

    /**
     * 复用表单填写页的模板描述，核对文本长度、复选状态及选项导出值。
     *
     * @param field 服务端从模板解析的字段描述
     * @param value 用户填写的草稿值
     * @return 类型和约束均符合模板时为 true
     * @author WangYunL
     * @since 2026-12-19
     */
    private static boolean valid(JsonNode field, JsonNode value) {
        String type = field.path("type").asText();
        if (CHECKBOX.equals(type)) {
            return value.isBoolean();
        }
        if (TEXT.equals(type)) {
            int limit = field.path("maxLength").asInt();
            return value.isTextual() && (limit <= 0 || value.textValue().length() <= limit);
        }
        if (!CHOICE.equals(type)) {
            return false;
        }
        JsonNode options = field.path("options");
        Set<String> allowed = new HashSet<>(options.size());
        for (JsonNode option : options) {
            allowed.add(option.path("value").asText());
        }
        if (field.path(MULTIPLE).asBoolean()) {
            return validSelection(value, allowed);
        }
        return value.isTextual() && (value.textValue().isEmpty() || field.path(EDITABLE).asBoolean() || allowed.contains(value.textValue()));
    }

    /**
     * 逐项核对多选字段，同一个选项最多选择一次。
     *
     * @param values 多选值数组
     * @param available 该字段可用的导出值，匹配后从本次校验集合中移除
     * @return 数组内所有值均为有效选项时返回 true
     * @author WangYunL
     * @since 2026-12-19
     */
    private static boolean validSelection(JsonNode values, Set<String> available) {
        if (!values.isArray()) {
            return false;
        }
        for (JsonNode value : values) {
            if (!value.isTextual() || !available.remove(value.textValue())) {
                return false;
            }
        }
        return true;
    }
}
