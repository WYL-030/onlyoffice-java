package com.onlyoffice.document.comparison;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** 在比较前后核对 Word 文件包，避免转换器将更改后缀的文件当作 Word 比较。@author WangYunL */
public final class ComparisonDocxPackage {
    private static final String CONTENT_TYPES = "[Content_Types].xml";
    private static final String DOCUMENT_BODY = "word/document.xml";
    private ComparisonDocxPackage() {
    }

    /** 对实际参与比较的稳定快照进行检查，区分用户文件与上游产物错误。@author WangYunL */
    public static void requireSource(Path path) {
        try {
            validate(path);
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "所选文件不是可比较的 DOCX，或文件已损坏");
        }
    }

    /** 读取 ZIP 中央目录并验证 Word 正文与内容类型清单均为非空条目。@author WangYunL */
    public static void validate(Path path) throws IOException {
        try (ZipFile docx = new ZipFile(path.toFile())) {
            if (!containsData(docx, CONTENT_TYPES) || !containsData(docx, DOCUMENT_BODY)) {
                throw new IOException("DOCX 文件缺少文档内容");
            }
        }
    }

    private static boolean containsData(ZipFile docx, String name) {
        ZipEntry entry = docx.getEntry(name);
        return entry != null && !entry.isDirectory() && entry.getSize() > 0;
    }
}
