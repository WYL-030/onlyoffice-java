package com.onlyoffice.pdf.inspection;

import com.fasterxml.jackson.databind.JsonNode;

import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.Map;

/** 仅接受发布表单中的四个文本字段，不从原属性推断或继承内容。@author WangYunL */
final class PdfPublicationProperties {
    private static final int MAX_CODE_POINTS = 256;
    private final Map<COSName, String> fields = new LinkedHashMap<>();

    static PdfPublicationProperties read(JsonNode source) {
        if (!source.isObject()) {
            throw invalid();
        }
        PdfPublicationProperties result = new PdfPublicationProperties();
        result.add(source, "title", COSName.TITLE);
        result.add(source, "author", COSName.AUTHOR);
        result.add(source, "subject", COSName.SUBJECT);
        result.add(source, "keywords", COSName.KEYWORDS);
        if (result.fields.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请至少填写一项发布属性");
        }
        return result;
    }

    private void add(JsonNode source, String key, COSName name) {
        JsonNode node = source.path(key);
        if (node.isMissingNode()) {
            return;
        }
        if (!node.isTextual()) {
            throw invalid();
        }
        String raw = node.textValue();
        if (raw.codePointCount(0, raw.length()) > MAX_CODE_POINTS || raw.codePoints().anyMatch(PdfPublicationProperties::invalidCodePoint)) {
            throw invalid();
        }
        String value = raw.trim();
        if (!value.isEmpty()) {
            fields.put(name, value);
        }
    }

    /** 按 Unicode 码点拒绝控制字符及孤立代理项，接受正常的补充字符。@author WangYunL */
    private static boolean invalidCodePoint(int codePoint) {
        return Character.isISOControl(codePoint) || Character.getType(codePoint) == Character.SURROGATE;
    }

    COSDictionary dictionary() {
        COSDictionary result = new COSDictionary();
        fields.forEach(result::setString);
        return result;
    }

    /** 重新读入产物后核对发布字段及其完整键集合。@author WangYunL */
    boolean matches(COSDictionary written) {
        return written.keySet().equals(fields.keySet()) &&
            fields.entrySet().stream().allMatch(field -> field.getValue().equals(written.getString(field.getKey())));
    }

    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "发布属性须为不含控制字符的文本，每项最多 256 个字符");
    }
}
