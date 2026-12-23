package com.onlyoffice.document.storage;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.editor.EditorSessions;
import com.onlyoffice.report.ReportDocumentAccess;
import com.onlyoffice.security.SessionIdentity;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** 共享回收站中的文件保留同一标识，移动前核验原状态及在线编辑周期。@author WangYunL */
@Service
class DocumentTrashService {
    private final LocalDocumentStore documents;
    private final ReportDocumentAccess reports;
    private final EditorSessions editors;

    DocumentTrashService(LocalDocumentStore documents, ReportDocumentAccess reports, EditorSessions editors) {
        this.documents = documents;
        this.reports = reports;
        this.editors = editors;
    }

    List<Entry> list() throws IOException {
        requireAuthority();
        Set<String> managed = reports.managedDocumentIds();
        return documents.trashed().stream().filter(file -> !file.isInternal() && !managed.contains(file.getId()))
            .map(Entry::new).sorted(Comparator.comparing((Entry entry) -> entry.movedAt).reversed()
                .thenComparing(entry -> entry.document.getId()))
            .collect(Collectors.toList());
    }

    /** 原状态与预期名称核对后方可移动；重新发送旧请求不会移走已经恢复的文件。@author WangYunL */
    void move(String id, JsonNode request) throws IOException {
        requireAuthority();
        String operation = operation(request.path("operationId"));
        String givenCycle = request.path("expectedCycle").asText("");
        String name = request.path("expectedName").asText("");
        boolean invalidCycle = !givenCycle.isEmpty() && !LocalDocumentStore.validId(givenCycle);
        if (invalidCycle || name.isEmpty()) {
            throw invalid("缺少文件状态，请刷新文件库");
        }
        synchronized (reports.writeLock()) {
            LocalDocumentStore.Document current = ordinary(id);
            DocumentTrashState state = current.trash();
            if (state.inTrash() && state.cycle.equals(operation)) {
                return;
            }
            boolean changed = !state.cycle.equals(givenCycle) || !current.getName().equals(name);
            if (state.inTrash() || state.cycle.equals(operation) || changed) {
                throw conflict("文件状态已变更，请刷新文件库后重试");
            }
            if (editors.hasActiveEditor(id)) {
                throw conflict("文档正在编辑或保存，请关闭编辑器并确认保存完成后重试");
            }
            documents.setTrash(current, DocumentTrashState.moved(operation, SessionIdentity.username()));
        }
    }

    /** 恢复同一轮文件可以重试，过期恢复请求不会作用到新一轮回收。@author WangYunL */
    void restore(String id, JsonNode request) throws IOException {
        requireAuthority();
        String cycle = operation(request.path("cycle"));
        synchronized (reports.writeLock()) {
            LocalDocumentStore.Document current = ordinary(id);
            DocumentTrashState state = current.trash();
            if (!state.cycle.equals(cycle)) {
                throw conflict("回收状态已变更，请刷新回收站");
            }
            if (state.inTrash()) {
                documents.setTrash(current, state.restored());
            }
        }
    }

    private LocalDocumentStore.Document ordinary(String id) throws IOException {
        LocalDocumentStore.Document source = documents.requireStored(id);
        if (source.isInternal() || reports.isManagedDocument(id)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "报告与内部文件请沿用各自的业务流程");
        }
        return source;
    }

    /** 单项和批量请求使用相同的回收站权限。@author WangYunL */
    static void requireAuthority() {
        if (!SessionIdentity.canManageLibraryTrash()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "当前账号无权管理共享文件库回收站");
        }
    }

    private static String operation(JsonNode request) {
        String id = request.asText("");
        if (!LocalDocumentStore.validId(id)) {
            throw invalid("回收操作标识无效，请重新操作");
        }
        return id;
    }

    private static ResponseStatusException invalid(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }

    private static ResponseStatusException conflict(String reason) {
        return new ResponseStatusException(HttpStatus.CONFLICT, reason);
    }

    /** 管理员可以查看移入时间及操作者，用原文件的描述区分同名项。@author WangYunL */
    static final class Entry {
        @JsonUnwrapped
        public final LocalDocumentStore.Document document;
        public final Instant movedAt;
        public final String movedBy;

        Entry(LocalDocumentStore.Document document) {
            this.document = document;
            this.movedAt = document.trash().movedAt;
            this.movedBy = document.trash().movedBy;
        }
    }
}
