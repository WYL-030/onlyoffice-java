package com.onlyoffice.report;

import com.onlyoffice.conversion.ConversionService;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.editor.EditorSessions;
import com.onlyoffice.editor.OnlyOfficeEditorService;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.Map;

/** 报告业务的内部文档端口，负责创建不可公开访问的工作稿和冻结快照。@author WangYunL */
@Service
public class ReportDocumentBridge {
    private static final String NO_CHANGES = "NO_CHANGES";
    private static final String STATUS_FIELD = "status";
    private final LocalDocumentStore store;
    private final OnlyOfficeEditorService editor;
    private final EditorSessions sessions;
    private final ConversionService conversion;

    ReportDocumentBridge(LocalDocumentStore store, OnlyOfficeEditorService editor, EditorSessions sessions,
                         ConversionService conversion) {
        this.store = store;
        this.editor = editor;
        this.sessions = sessions;
        this.conversion = conversion;
    }

    public String copy(String documentId, String title) throws IOException {
        try (InputStream input = Files.newInputStream(store.require(documentId).content())) {
            return store.uploadInternal(title, input).getId();
        }
    }

    public byte[] read(String id) throws IOException {
        return Files.readAllBytes(store.require(id).content());
    }

    public String create(String title, byte[] data) throws IOException {
        try (InputStream input = new ByteArrayInputStream(data)) {
            return store.uploadInternal(title, input).getId();
        }
    }

    public String fileType(String id) throws IOException {
        return store.require(id).getFileType();
    }

    public boolean isInternal(String id) throws IOException {
        return store.require(id).isInternal();
    }

    public Map<String, Object> editorStatus(String key) {
        Map<String, Object> status = editor.status(key);
        if (NO_CHANGES.equals(status.get(STATUS_FIELD))) {
            status.put(STATUS_FIELD, "UNCHANGED");
        }
        return status;
    }

    public void requireEditorClosed(String id) {
        if (sessions.hasActiveEditor(id)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "请关闭在线编辑窗口并等待保存完成");
        }
    }

    public byte[] convertToPdf(String id) throws IOException {
        try (ConversionService.Result result = conversion.documentToPdf(id, null)) {
            return result.readBytes();
        }
    }

    /** 将按模板数据生成的临时 Word 转为 PDF，不写入成品文档库。@author WangYunL */
    public byte[] previewDocxToPdf(String title, byte[] data) throws IOException {
        try (InputStream input = new ByteArrayInputStream(data);
             ConversionService.Result result = conversion.previewDocxToPdf("preview.docx", input, title)) {
            return result.readBytes();
        }
    }
}
