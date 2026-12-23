package com.onlyoffice.document.tag;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.storage.DocumentDigest;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** 标签颜色、名称和批量文件标识的业务校验。@author WangYunL */
final class DocumentTagPolicy {
    private static final int MAX_NAME = 32;
    private static final int MAX_BATCH = 20;
    private static final Pattern ID = Pattern.compile("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}");
    private static final Pattern SPACE = Pattern.compile("[\\s\\p{Z}]+", Pattern.UNICODE_CHARACTER_CLASS);
    private static final Set<String> COLORS = new HashSet<>(Arrays.asList("blue", "green", "orange", "purple", "rose", "slate"));

    private DocumentTagPolicy() {
    }

    static String name(JsonNode node) {
        String label = SPACE.matcher(node.asText("")).replaceAll(" ").trim();
        if (!node.isTextual() || label.isEmpty() || label.codePointCount(0, label.length()) > MAX_NAME
            || label.codePoints().anyMatch(Character::isISOControl)) {
            throw invalid("标签名称须为 1 至 " + MAX_NAME + " 个字符");
        }
        return label;
    }

    static String nameKey(String label) {
        String normalized = Normalizer.normalize(label, Normalizer.Form.NFKC);
        return DocumentDigest.sha256(SPACE.matcher(normalized).replaceAll(" ").trim().toLowerCase(Locale.ROOT));
    }

    static String color(JsonNode node) {
        String color = node.asText("blue");
        if (!COLORS.contains(color)) {
            throw invalid("请选择预设的标签颜色");
        }
        return color;
    }

    static String id(String value) {
        if (!ID.matcher(value).matches()) {
            throw invalid("标签或文件标识无效");
        }
        return value;
    }

    static List<String> files(JsonNode node) {
        if (!node.isArray() || node.isEmpty() || node.size() > MAX_BATCH) {
            throw invalid("请选择 1 至 " + MAX_BATCH + " 个文件");
        }
        Set<String> files = new LinkedHashSet<>(node.size());
        for (JsonNode file : node) {
            files.add(id(file.asText("")));
        }
        return new ArrayList<>(files);
    }

    static boolean assigned(JsonNode node) {
        if (!node.isBoolean()) {
            throw invalid("请选择添加或移除标签");
        }
        return node.asBoolean();
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
