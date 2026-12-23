package com.onlyoffice.document;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.report.ReportDocumentAccess;
import com.onlyoffice.security.SessionIdentity;

import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** 文件库和个人记录共用当前登录账号的文档可见范围。@author WangYunL */
@Service
public class DocumentLibraryQuery {
    private final LocalDocumentStore store;
    private final ReportDocumentAccess reportAccess;

    DocumentLibraryQuery(LocalDocumentStore store, ReportDocumentAccess reportAccess) {
        this.store = store;
        this.reportAccess = reportAccess;
    }

    public List<LocalDocumentStore.Document> visible() throws IOException {
        return entries().stream().map(entry -> entry.document).collect(Collectors.toList());
    }

    /** 公用原有可见范围，并在同一次扫描中提供文件管理入口的资格。@author WangYunL */
    public List<Entry> entries() throws IOException {
        Set<String> hidden = reportAccess.hiddenDocumentIds(
            SessionIdentity.username(), SessionIdentity.isAdmin(), SessionIdentity.isReviewer());
        Set<String> managed = reportAccess.managedDocumentIds();
        return store.list().stream()
            .filter(document -> !document.isInternal() || managed.contains(document.getId()))
            .filter(document -> !hidden.contains(document.getId()))
            .map(document -> new Entry(document, !document.isInternal() && !managed.contains(document.getId())))
            .collect(Collectors.toList());
    }

    /** 原列表字段继续平铺返回，附带普通文件管理资格。@author WangYunL */
    public static final class Entry {
        @JsonUnwrapped
        public final LocalDocumentStore.Document document;
        public final boolean fileManagementAllowed;

        Entry(LocalDocumentStore.Document document, boolean fileManagementAllowed) {
            this.document = document;
            this.fileManagementAllowed = fileManagementAllowed;
        }
    }
}
