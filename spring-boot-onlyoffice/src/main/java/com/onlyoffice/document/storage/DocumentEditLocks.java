package com.onlyoffice.document.storage;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.editor.EditorSessions;
import com.onlyoffice.report.ReportDocumentAccess;
import com.onlyoffice.security.SessionIdentity;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;

/** 操作与编辑会话、保存和回收共用写入锁，普通文档可作为只读定稿保留。@author WangYunL */
@Service
class DocumentEditLocks {
    private final LocalDocumentStore documents;
    private final ReportDocumentAccess reports;
    private final EditorSessions sessions;
    private final DocumentFileManagement files;

    DocumentEditLocks(LocalDocumentStore documents, ReportDocumentAccess reports, EditorSessions sessions,
                      DocumentFileManagement files) {
        this.documents = documents;
        this.reports = reports;
        this.sessions = sessions;
        this.files = files;
    }

    LocalDocumentStore.Document set(String id, JsonNode request) throws IOException {
        if (!SessionIdentity.canManageSharedLibrary()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "当前账号无权修改文件编辑锁");
        }
        JsonNode value = request.path("locked");
        JsonNode revision = request.path("expectedLockRevision");
        if (!value.isBoolean() || !revision.isTextual()) {
            throw invalidRevision();
        }
        String expected = revision.asText();
        if (!expected.isEmpty() && !LocalDocumentStore.validId(expected)) {
            throw invalidRevision();
        }
        synchronized (reports.writeLock()) {
            LocalDocumentStore.Document current = files.requireOrdinary(id);
            if (!current.isEditable()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "此文件格式直接以只读方式打开");
            }
            boolean locked = value.asBoolean();
            if (current.isEditLocked() == locked) {
                return current;
            }
            if (!current.getEditLockRevision().equals(expected)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "文件编辑锁已更新，请刷新后重试");
            }
            if (locked && sessions.hasActiveEditor(id)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "文件正在编辑或保存，请关闭编辑器并确认保存后再锁定");
            }
            return documents.setEditLock(current, DocumentEditLock.changeTo(locked));
        }
    }

    private static ResponseStatusException invalidRevision() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "缺少有效的文件编辑锁状态，请刷新后重试");
    }
}
