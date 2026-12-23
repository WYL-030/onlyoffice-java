package com.onlyoffice.document.folder;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.storage.DocumentDigest;
import com.onlyoffice.document.storage.LocalDocumentStore;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** 统一处理目录名称、位置标识和一次移动的文件范围。@author WangYunL */
public final class LibraryFolderRequests {
    private static final int MAX_NAME = 80;
    private static final int MAX_FILES = 20;
    private static final String FORBIDDEN = "\\/:*?\"<>|";

    private LibraryFolderRequests() {
    }

    static String name(JsonNode node) {
        String value = node.isTextual() ? node.textValue().trim() : "";
        if (value.isEmpty() || value.length() > MAX_NAME || value.codePoints().anyMatch(LibraryFolderRequests::badCharacter)) {
            throw invalid("文件夹名称应为 1 至 80 字符，且不含路径符号");
        }
        return value;
    }

    static String nameKey(String name) {
        return DocumentDigest.sha256(Normalizer.normalize(name, Normalizer.Form.NFKC).trim().toLowerCase(Locale.ROOT));
    }

    private static boolean badCharacter(int character) {
        return FORBIDDEN.indexOf(character) >= 0 || Character.isISOControl(character);
    }

    public static String uuid(String value) {
        if (!LocalDocumentStore.validId(value)) {
            throw invalid("文件或操作标识无效");
        }
        return value;
    }

    public static String folder(JsonNode node) {
        String value = node.asText("");
        return LibraryFolderStore.ROOT.equals(value) ? value : uuid(value);
    }

    static List<FileMove> files(JsonNode node) {
        if (!node.isArray() || node.isEmpty() || node.size() > MAX_FILES) {
            throw invalid("一次可以移动 1 至 20 个文件");
        }
        Set<String> seen = new HashSet<>(node.size());
        List<FileMove> moves = new ArrayList<>(node.size());
        for (JsonNode item : node) {
            String id = uuid(item.path("fileId").asText());
            if (!seen.add(id)) {
                throw invalid("待移动的文件标识重复");
            }
            moves.add(new FileMove(id, folder(item.path("expectedFolderId"))));
        }
        return moves;
    }

    private static ResponseStatusException invalid(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }

    /** 单个文件的原位置用于发现其他窗口的并发移动。@author WangYunL */
    static final class FileMove {
        final String id;
        final String from;

        FileMove(String id, String from) {
            this.id = id;
            this.from = from;
        }
    }
}
