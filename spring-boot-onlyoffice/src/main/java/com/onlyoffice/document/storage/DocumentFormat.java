package com.onlyoffice.document.storage;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Locale;

/** 集中维护原系统支持的文档类型、媒体类型及可编辑范围。@author WangYunL */
public enum DocumentFormat {
    /** Word 开放 XML 文档，可编辑。 */
    DOCX("word", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", true),
    /** Excel 开放 XML 工作簿，可编辑。 */
    XLSX("cell", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", true),
    /** PowerPoint 开放 XML 演示文稿，可编辑。 */
    PPTX("slide", "application/vnd.openxmlformats-officedocument.presentationml.presentation", true),
    /** 旧版 Word 文档。 */
    DOC("word", "application/msword", false),
    /** 旧版 Excel 工作簿。 */
    XLS("cell", "application/vnd.ms-excel", false),
    /** 旧版 PowerPoint 演示文稿。 */
    PPT("slide", "application/vnd.ms-powerpoint", false),
    /** OpenDocument 文本文档。 */
    ODT("word", "application/vnd.oasis.opendocument.text", false),
    /** OpenDocument 电子表格。 */
    ODS("cell", "application/vnd.oasis.opendocument.spreadsheet", false),
    /** OpenDocument 演示文稿。 */
    ODP("slide", "application/vnd.oasis.opendocument.presentation", false),
    /** 纯文本文档。 */
    TXT("word", "text/plain", false),
    /** 富文本文档。 */
    RTF("word", "application/rtf", false),
    /** 可重排的电子书，另存 DOCX 后编辑。@author WangYunL */
    EPUB("word", "application/epub+zip", false),
    /** 逗号分隔的数据文件。 */
    CSV("cell", "text/csv", false),
    /** 可移植文档格式。 */
    PDF(null, "application/pdf", false),
    /** PNG 图片，使用浏览器快速预览。 */
    PNG(null, "image/png", false),
    /** JPEG 图片，使用浏览器快速预览。 */
    JPG(null, "image/jpeg", false),
    /** JPEG 扩展名别名。 */
    JPEG(null, "image/jpeg", false),
    /** GIF 图片，使用浏览器快速预览。 */
    GIF(null, "image/gif", false),
    /** WebP 图片，使用浏览器快速预览。 */
    WEBP(null, "image/webp", false);

    private final String documentType;
    private final String mediaType;
    private final boolean editable;

    DocumentFormat(String documentType, String mediaType, boolean editable) {
        this.documentType = documentType;
        this.mediaType = mediaType;
        this.editable = editable;
    }

    public static DocumentFormat fromName(String name) {
        int dot = name.lastIndexOf('.');
        if (dot > 0) {
            try {
                return valueOf(name.substring(dot + 1).toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
                // 扩展名不在支持清单，返回页面可理解的提示。@author WangYunL
            }
        }
        throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "暂不支持该文件格式");
    }

    public String extension() { return name().toLowerCase(Locale.ROOT); }
    public String documentType() { return documentType; }
    public String mediaType() { return mediaType; }
    public boolean editable() { return editable; }

    /** 只有指定的栅格图片进入浏览器图片预览流程。@author WangYunL */
    public boolean imagePreview() { return mediaType.startsWith("image/"); }

    /** 旧版或开放格式生成新的 Office 文件，原文件始终作为来源保留。@author WangYunL */
    public DocumentFormat editableCopyFormat() {
        switch (this) {
            case DOC:
            case ODT:
            case RTF:
            case EPUB:
                return DOCX;
            case XLS:
            case ODS:
                return XLSX;
            case PPT:
            case ODP:
                return PPTX;
            default:
                return null;
        }
    }
}
