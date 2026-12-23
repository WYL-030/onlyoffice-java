package com.onlyoffice.document.storage;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Locale;
import java.util.regex.Pattern;

/** 文件管理采用完整名称输入，旧文件格式及扩展名大小写保持原样。@author WangYunL */
public final class DocumentFileNamePolicy {
    private static final String DOT = ".";
    private static final Pattern FORBIDDEN = Pattern.compile("[\\\\/:*?\"<>|]");
    private static final Pattern RESERVED = Pattern.compile("(?i)(?:CON|PRN|AUX|NUL|COM[1-9¹²³]|LPT[1-9¹²³])(?: *\\..*)?");

    private DocumentFileNamePolicy() {
    }

    public static String withExistingExtension(JsonNode value, String existing) {
        String requestedName = value.isTextual() ? value.textValue() : "";
        String name = requestedName.trim();
        String extension = existing.substring(existing.lastIndexOf(DOT));
        boolean hasInvalidCodePoint = requestedName.codePoints().anyMatch(DocumentFileNamePolicy::invalidCodePoint);
        if (name.length() > LocalDocumentStore.MAX_FILENAME_LENGTH || FORBIDDEN.matcher(name).find() || hasInvalidCodePoint) {
            throw invalidName();
        }
        if (name.length() <= extension.length() || !name.toLowerCase(Locale.ROOT).endsWith(extension.toLowerCase(Locale.ROOT))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请填写文件名并保留扩展名 " + extension);
        }
        String stem = name.substring(0, name.length() - extension.length()).trim();
        if (stem.isEmpty() || stem.endsWith(DOT) || RESERVED.matcher(stem).matches()) {
            throw invalidName();
        }
        return stem + extension;
    }

    private static boolean invalidCodePoint(int code) {
        return Character.isISOControl(code) || code >= Character.MIN_SURROGATE && code <= Character.MAX_SURROGATE;
    }

    private static ResponseStatusException invalidName() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "请输入有效文件名，含扩展名最多 200 字符");
    }
}
