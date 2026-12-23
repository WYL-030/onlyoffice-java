package com.onlyoffice.document.batch;

import com.onlyoffice.document.folder.LibraryFolderTree;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 解析批量及目录下载的 UTF-8 SHA-256 清单，条目使用相对路径。@author WangYunL */
final class BatchChecksumManifest {
    private static final Pattern LINE = Pattern.compile("^([0-9a-fA-F]{64}) [ *](.+)$", Pattern.DOTALL);
    private static final String LINE_BREAK = "\r?\n";
    private static final String UTF8_BOM = "\uFEFF";

    private BatchChecksumManifest() {
    }

    static Map<String, String> parse(byte[] bytes) {
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException failure) {
            throw invalid("SHA-256 清单应使用 UTF-8 编码");
        }
        if (text.startsWith(UTF8_BOM)) {
            text = text.substring(1);
        }
        Map<String, String> items = new LinkedHashMap<>();
        Set<String> names = new HashSet<>();
        for (String line : text.split(LINE_BREAK)) {
            Matcher matcher = LINE.matcher(line);
            if (!matcher.matches() || !validPath(matcher.group(2))) {
                throw invalid("SHA-256 清单包含无效记录");
            }
            String name = matcher.group(2);
            if (DocumentBatchArchive.CHECKSUMS.equalsIgnoreCase(name) || !names.add(name.toLowerCase(Locale.ROOT))) {
                throw invalid("SHA-256 清单包含自身或重复文件名");
            }
            items.put(name, matcher.group(1).toLowerCase(Locale.ROOT));
            if (items.size() > LibraryFolderArchive.MAX_FILES) {
                throw invalid("SHA-256 清单最多校验 " + LibraryFolderArchive.MAX_FILES + " 个文件");
            }
        }
        if (items.isEmpty()) {
            throw invalid("SHA-256 清单没有文件记录");
        }
        return items;
    }

    /** 逐段校验相对路径，拒绝空路径段和相对目录操作符。@author WangYunL */
    static boolean validPath(String path) {
        String[] parts = path.split("/", -1);
        if (parts.length > LibraryFolderTree.MAX_DEPTH + 1) {
            return false;
        }
        for (String name : parts) {
            String segment = name.trim();
            boolean relativeDirectory = ".".equals(segment) || "..".equals(segment);
            if (segment.isEmpty() || relativeDirectory || DocumentBatchArchive.ILLEGAL_ENTRY_CHARACTERS.matcher(name).find()) {
                return false;
            }
        }
        return true;
    }

    static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, message);
    }
}
