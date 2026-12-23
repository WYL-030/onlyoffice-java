package com.onlyoffice.word.inspection;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** 大纲导出保留 TXT 默认值，Markdown 作为可选格式。@author WangYunL */
enum WordOutlineExportFormat {
    /** 现有纯文本格式。 */
    TEXT("txt", "text/plain;charset=UTF-8"),
    /** 标题、列表及表格使用 Markdown 标记。 */
    MARKDOWN("md", "text/markdown;charset=UTF-8");

    final String extension;
    final String contentType;

    WordOutlineExportFormat(String extension, String contentType) {
        this.extension = extension;
        this.contentType = contentType;
    }

    static WordOutlineExportFormat read(String value) {
        for (WordOutlineExportFormat format : values()) {
            if (format.extension.equals(value)) {
                return format;
            }
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "章节导出格式须为 TXT 或 Markdown");
    }
}
