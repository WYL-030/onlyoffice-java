package com.onlyoffice.editor;

import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.security.SessionIdentity;

import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/** 将已获授权的两份工作簿快照签发为独立、只读的原生表格视图。@author WangYunL */
@Service
public final class WorkbookPreviewEditor {
    private final EditorSessions sessions;
    private final EditorConfigBuilder configs;

    WorkbookPreviewEditor(EditorSessions sessions, EditorConfigBuilder configs) {
        this.sessions = sessions;
        this.configs = configs;
    }

    /** 让公式检查在原有只读查看器内定位同一份工作簿快照。@author WangYunL */
    public Map<String, Object> openSingle(LocalDocumentStore.Document document, Path snapshot) throws IOException {
        EditorSessions.Session session = sessions.openPreparedViewer(document, snapshot, SessionIdentity.username());
        try {
            return configs.buildWorkbookViewer(session);
        } catch (RuntimeException failure) {
            sessions.discardPreview(session);
            throw failure;
        }
    }

    public Map<String, Object> open(LocalDocumentStore.Document original, Path originalSnapshot,
                                    LocalDocumentStore.Document revised, Path revisedSnapshot) throws IOException {
        String user = SessionIdentity.username();
        EditorSessions.Session left = sessions.openPreparedViewer(original, originalSnapshot, user);
        EditorSessions.Session right = null;
        try {
            right = sessions.openPreparedViewer(revised, revisedSnapshot, user);
            Map<String, Object> originalConfig = configs.buildWorkbookViewer(left);
            Map<String, Object> response = new LinkedHashMap<>(4);
            response.put("documentServerUrl", originalConfig.get("documentServerUrl"));
            response.put("originalConfig", originalConfig.get("config"));
            response.put("revisedConfig", configs.buildWorkbookViewer(right).get("config"));
            return response;
        } catch (IOException | RuntimeException failure) {
            sessions.discardPreview(right);
            sessions.discardPreview(left);
            throw failure;
        }
    }
}
