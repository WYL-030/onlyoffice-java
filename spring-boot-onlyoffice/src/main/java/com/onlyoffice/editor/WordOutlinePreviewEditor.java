package com.onlyoffice.editor;

import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.security.SessionIdentity;

import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;

/** 为已授权的大纲定位副本签发只读书签会话。@author WangYunL */
@Service
public final class WordOutlinePreviewEditor {
    private final EditorSessions sessions;
    private final EditorConfigBuilder configs;

    WordOutlinePreviewEditor(EditorSessions sessions, EditorConfigBuilder configs) {
        this.sessions = sessions;
        this.configs = configs;
    }

    public Map<String, Object> open(LocalDocumentStore.Document file, Path copy) throws IOException {
        EditorSessions.Session session = sessions.openPreparedViewer(file, copy, SessionIdentity.username());
        try {
            return configs.buildOutlineViewer(session);
        } catch (RuntimeException failure) {
            sessions.discardPreview(session);
            throw failure;
        }
    }
}
