package com.onlyoffice.document.storage;

import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Locale;

/** 生成可直接交给在线编辑器的空白 Office 文件。@author WangYunL */
@Component
public class BlankOfficeFiles {
    private final LocalDocumentStore store;

    BlankOfficeFiles(LocalDocumentStore store) {
        this.store = store;
    }

    /** 统一使用文件库发布流程，文件扩展名由合法的输出格式决定。@author WangYunL */
    public LocalDocumentStore.Document create(String requestedName, String type) throws IOException {
        DocumentFormat format = blankFormat(type);
        String name = fileName(requestedName, format);
        try (ByteArrayInputStream input = new ByteArrayInputStream(write(format))) {
            return store.upload(name, input);
        }
    }

    /** 普通新建与目录内新建共用空白文件类型。@author WangYunL */
    public static DocumentFormat blankFormat(String type) {
        DocumentFormat format = DocumentFormat.fromName("document." + type);
        if (!format.editable()) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "可新建的类型为 DOCX、XLSX、PPTX");
        }
        return format;
    }

    /** 空白新建和从模板创建共用名称校验。@author WangYunL */
    public static String fileName(String requestedName, DocumentFormat format) {
        String name = requestedName.trim();
        String suffix = "." + format.extension();
        if (name.toLowerCase(Locale.ROOT).endsWith(suffix)) {
            name = name.substring(0, name.length() - suffix.length()).trim();
        }
        if (name.isEmpty() || name.length() + suffix.length() > LocalDocumentStore.MAX_FILENAME_LENGTH
            || name.codePoints().anyMatch(Character::isISOControl)
            || name.matches(".*[\\\\/:*?\"<>|].*")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请输入有效的文件名，含扩展名最多 200 字符");
        }
        return name + suffix;
    }

    /** 使用 POI 生成最小有效包，表格含工作表，演示文稿含首张幻灯片。@author WangYunL */
    public byte[] write(DocumentFormat format) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        switch (format) {
            case DOCX:
                try (XWPFDocument document = new XWPFDocument()) {
                    document.createParagraph();
                    document.write(output);
                }
                break;
            case XLSX:
                try (XSSFWorkbook workbook = new XSSFWorkbook()) {
                    workbook.createSheet("Sheet1");
                    workbook.write(output);
                }
                break;
            case PPTX:
                try (XMLSlideShow slides = new XMLSlideShow()) {
                    slides.createSlide();
                    slides.write(output);
                }
                break;
            default:
                throw new IllegalArgumentException("不支持的空白文档格式");
        }
        return output.toByteArray();
    }
}
