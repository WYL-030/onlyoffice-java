package com.onlyoffice.workbook.copy;

import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.xmlbeans.XmlObject;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTWorksheet;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.WorksheetDocument;
import org.springframework.http.HttpStatus;
import org.springframework.util.StreamUtils;
import org.springframework.web.server.ResponseStatusException;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/** 只替换明确选定的工作表，逐项复制其余部件。@author WangYunL */
final class WorkbookWorksheetCopies {
    private static final String SIGNATURE_ORIGIN = "http://schemas.openxmlformats.org/package/2006/relationships/digital-signature/origin";

    private WorkbookWorksheetCopies() {
    }

    static void requireUnsigned(XSSFWorkbook workbook, String operation) {
        if (workbook.getPackage().getRelationshipsByType(SIGNATURE_ORIGIN).size() > 0) {
            throw signed(operation);
        }
    }

    static String partName(XSSFSheet sheet) {
        return sheet.getPackagePart().getPartName().getName().substring(1);
    }

    static void write(Path source, Path output, Map<String, XSSFSheet> parts, String operation, Edit edit) throws IOException {
        write(source, output, parts, operation, edit, Collections.emptyMap());
    }

    /** 修改工作表时可同时写出明确指定的现有工作簿部件。@author WangYunL */
    static void write(Path source, Path output, Map<String, XSSFSheet> parts, String operation, Edit edit,
                      Map<String, XmlObject> workbookParts) throws IOException {
        Map<String, XmlObject> remaining = new HashMap<>(workbookParts);
        try (ZipFile original = new ZipFile(source.toFile());
             ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(output)))) {
            Enumeration<? extends ZipEntry> entries = original.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (name.startsWith("_xmlsignatures/")) {
                    throw signed(operation);
                }
                zip.putNextEntry(new ZipEntry(name));
                XSSFSheet sheet = parts.remove(name);
                XmlObject workbookPart = remaining.remove(name);
                if (sheet != null) {
                    WorksheetDocument copy = WorksheetDocument.Factory.newInstance();
                    copy.setWorksheet(sheet.getCTWorksheet());
                    edit.apply(sheet, copy.getWorksheet());
                    copy.save(zip);
                } else if (workbookPart != null) {
                    workbookPart.save(zip);
                } else if (!entry.isDirectory()) {
                    try (InputStream bytes = original.getInputStream(entry)) {
                        StreamUtils.copy(bytes, zip);
                    }
                }
                zip.closeEntry();
            }
        }
        if (!parts.isEmpty() || !remaining.isEmpty()) {
            throw new IOException("工作簿缺少所选工作表部件");
        }
    }

    private static ResponseStatusException signed(String operation) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "工作簿包含数字签名，无法生成" + operation);
    }

    /** 更改工作表的独立 XML 副本。@author WangYunL */
    @FunctionalInterface
    interface Edit {
        /**
         * 写入当前功能负责的字段。
         * @param sheet 原始工作表及其部件身份
         * @param copy 工作表的独立副本
         */
        void apply(XSSFSheet sheet, CTWorksheet copy);
    }
}
