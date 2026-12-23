package com.onlyoffice.document.tag;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.activity.DocumentActivityStore;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.report.ReportDocumentAccess;
import com.onlyoffice.security.SessionIdentity;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** 个人标签只应用于普通文件库，写入前验证整批文件资格。@author WangYunL */
@Service
class DocumentTagService {
    private final LocalDocumentStore documents;
    private final ReportDocumentAccess reports;
    private final DocumentTagStore tags;

    DocumentTagService(LocalDocumentStore documents, ReportDocumentAccess reports, DocumentTagStore tags) {
        this.documents = documents;
        this.reports = reports;
        this.tags = tags;
    }

    Map<String, Object> list() throws IOException {
        Set<String> managed = reports.managedDocumentIds();
        Set<String> eligible = documents.list().stream()
            .filter(file -> !file.isInternal() && !managed.contains(file.getId()))
            .map(LocalDocumentStore.Document::getId)
            .collect(Collectors.toSet());
        List<DocumentTagStore.Tag> entries = tags.list(owner());
        for (DocumentTagStore.Tag tag : entries) {
            tag.fileIds.retainAll(eligible);
        }
        Map<String, Object> result = new LinkedHashMap<>(2);
        result.put("tags", entries);
        result.put("eligibleFileIds", eligible);
        return result;
    }

    DocumentTagStore.Tag create(JsonNode request) {
        String name = DocumentTagPolicy.name(request.path("name"));
        String color = DocumentTagPolicy.color(request.path("color"));
        DocumentTagStore.Tag tag = new DocumentTagStore.Tag(UUID.randomUUID().toString(), name, color);
        try {
            tags.insert(owner(), tag, DocumentTagPolicy.nameKey(name));
        } catch (DuplicateKeyException ignored) {
            throw duplicate();
        }
        return tag;
    }

    void rename(String id, JsonNode request) {
        String name = DocumentTagPolicy.name(request.path("name"));
        String color = DocumentTagPolicy.color(request.path("color"));
        DocumentTagStore.Tag tag = new DocumentTagStore.Tag(DocumentTagPolicy.id(id), name, color);
        try {
            if (!tags.rename(owner(), tag, DocumentTagPolicy.nameKey(name))) {
                throw missing();
            }
        } catch (DuplicateKeyException ignored) {
            throw duplicate();
        }
    }

    void remove(String id) {
        if (!tags.remove(owner(), DocumentTagPolicy.id(id))) {
            throw missing();
        }
    }

    void changeLinks(String id, JsonNode request) throws IOException {
        String tagId = DocumentTagPolicy.id(id);
        List<String> fileIds = DocumentTagPolicy.files(request.path("fileIds"));
        boolean assigned = DocumentTagPolicy.assigned(request.path("assigned"));
        Set<String> managed = reports.managedDocumentIds();
        for (String fileId : fileIds) {
            LocalDocumentStore.Document file = documents.require(fileId);
            if (file.isInternal() || managed.contains(fileId)) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "个人标签仅用于普通文件库");
            }
        }
        if (!tags.changeLinks(owner(), tagId, fileIds, assigned)) {
            throw missing();
        }
    }

    private static String owner() {
        return DocumentActivityStore.accountKey(SessionIdentity.username());
    }

    private static ResponseStatusException duplicate() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "已存在同名标签");
    }

    private static ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "该个人标签已不存在");
    }
}
