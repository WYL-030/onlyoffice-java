package com.onlyoffice.document.folder;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.report.ReportDocumentAccess;
import com.onlyoffice.security.SessionIdentity;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/** 共享文件夹只组织普通文件，移动不更改其身份、内容和权限。@author WangYunL */
@Service
public class LibraryFolderService {
    private final LocalDocumentStore documents;
    private final ReportDocumentAccess reports;
    private final LibraryFolderStore folders;

    LibraryFolderService(LocalDocumentStore documents, ReportDocumentAccess reports, LibraryFolderStore folders) {
        this.documents = documents;
        this.reports = reports;
        this.folders = folders;
    }

    Map<String, Object> catalog() throws IOException {
        Set<String> visible = sharedDocuments().stream()
            .map(LocalDocumentStore.Document::getId).collect(Collectors.toSet());
        return folders.locked(() -> {
            Map<String, String> locations = folders.locations();
            locations.keySet().retainAll(visible);
            Map<String, Object> result = new LinkedHashMap<>(3);
            result.put("folders", folders.folders());
            result.put("locations", locations);
            result.put("canManage", SessionIdentity.canManageSharedLibrary());
            return result;
        });
    }

    /** 目录浏览与整目录下载共享普通文件范围，回收站、报告和内部文件均不参与。@author WangYunL */
    public List<LocalDocumentStore.Document> sharedDocuments() throws IOException {
        Set<String> managed = reports.managedDocumentIds();
        return documents.list().stream()
            .filter(file -> !file.isInternal() && !managed.contains(file.getId()))
            .collect(Collectors.toList());
    }

    /** 在同一目录事务内固定业务读取的分支和文件位置。@author WangYunL */
    public LibraryFolderScope readScope(String id, boolean includeChildren) {
        return folders.locked(() -> new LibraryFolderScope(id, includeChildren, folders.folders(), folders.locations()));
    }

    LibraryFolderStore.Folder create(JsonNode request) {
        requireAuthority();
        String operation = LibraryFolderRequests.uuid(request.path("operationId").asText());
        String id = UUID.nameUUIDFromBytes(("folder\n" + SessionIdentity.username() + '\n' + operation).getBytes(StandardCharsets.UTF_8)).toString();
        String name = LibraryFolderRequests.name(request.path("name"));
        String parent = LibraryFolderRequests.folder(request.path("parentId"));
        return change(() -> {
            LibraryFolderTree tree = new LibraryFolderTree(folders.folders());
            LibraryFolderStore.Folder existing = tree.find(id);
            if (existing != null) {
                if (existing.name.equals(name) && existing.parentId.equals(parent)) {
                    return existing;
                }
                throw conflict("该次新建标识已绑定其他文件夹状态");
            }
            tree.checkCreate(parent);
            folders.create(id, parent, name, LibraryFolderRequests.nameKey(name));
            return new LibraryFolderTree(folders.folders()).require(id);
        });
    }

    void rename(String id, JsonNode request) {
        requireAuthority();
        String name = LibraryFolderRequests.name(request.path("name"));
        String expected = LibraryFolderRequests.name(request.path("expectedName"));
        change(() -> {
            LibraryFolderStore.Folder folder = new LibraryFolderTree(folders.folders()).require(id);
            if (!folder.name.equals(name)) {
                if (!folder.name.equals(expected)) {
                    throw conflict("文件夹名称已变化，请刷新目录");
                }
                folders.rename(id, name, LibraryFolderRequests.nameKey(name));
            }
            return null;
        });
    }

    void move(String id, JsonNode request) {
        requireAuthority();
        String expected = LibraryFolderRequests.folder(request.path("expectedParentId"));
        String parent = LibraryFolderRequests.folder(request.path("parentId"));
        change(() -> {
            LibraryFolderTree tree = new LibraryFolderTree(folders.folders());
            LibraryFolderStore.Folder folder = tree.require(id);
            if (!folder.parentId.equals(parent)) {
                if (!folder.parentId.equals(expected)) {
                    throw conflict("文件夹位置已变化，请刷新目录");
                }
                tree.checkMove(id, parent);
                folders.move(id, parent);
            }
            return null;
        });
    }

    void remove(String id, JsonNode request) {
        requireAuthority();
        String expected = LibraryFolderRequests.name(request.path("expectedName"));
        synchronized (reports.writeLock()) {
            change(() -> {
                LibraryFolderTree tree = new LibraryFolderTree(folders.folders());
                LibraryFolderStore.Folder folder = tree.find(id);
                if (folder == null) {
                    return null;
                }
                if (!folder.name.equals(expected)) {
                    throw conflict("文件夹名称已变化，请刷新目录");
                }
                if (tree.hasChildren(id) || hasStoredFile(id)) {
                    throw conflict("文件夹仍含子目录或文件，含回收站关联，暂不能移除");
                }
                folders.removeUnusedLocations(id);
                folders.remove(id);
                return null;
            });
        }
    }

    private boolean hasStoredFile(String folder) {
        return folders.locations().entrySet().stream()
            .anyMatch(entry -> folder.equals(entry.getValue()) && documents.containsStored(entry.getKey()));
    }

    /** 先验证整批可移动且原位置一致，再改写关联；版本、分享和回收仍按原文件 ID 工作。@author WangYunL */
    void moveFiles(JsonNode request) throws IOException {
        requireAuthority();
        String destination = LibraryFolderRequests.folder(request.path("folderId"));
        List<LibraryFolderRequests.FileMove> files = LibraryFolderRequests.files(request.path("files"));
        synchronized (reports.writeLock()) {
            Set<String> managed = reports.managedDocumentIds();
            for (LibraryFolderRequests.FileMove selected : files) {
                LocalDocumentStore.Document file = documents.require(selected.id);
                if (file.isInternal() || managed.contains(selected.id)) {
                    throw new ResponseStatusException(HttpStatus.FORBIDDEN, "报告和内部文件请沿用业务流程");
                }
            }
            change(() -> placeAll(destination, files));
        }
    }

    private Void placeAll(String destination, List<LibraryFolderRequests.FileMove> files) {
        new LibraryFolderTree(folders.folders()).requireDestination(destination);
        Map<String, String> before = folders.locations();
        for (LibraryFolderRequests.FileMove selected : files) {
            String current = before.getOrDefault(selected.id, LibraryFolderStore.ROOT);
            if (!current.equals(selected.from) && !current.equals(destination)) {
                throw conflict("部分文件的位置已变化，请刷新目录后重试");
            }
        }
        for (LibraryFolderRequests.FileMove selected : files) {
            String current = before.getOrDefault(selected.id, LibraryFolderStore.ROOT);
            if (!current.equals(destination)) {
                folders.place(selected.id, current, destination);
            }
        }
        return null;
    }

    private <T> T change(Supplier<T> operation) {
        try {
            return folders.locked(operation);
        } catch (DuplicateKeyException ignored) {
            throw conflict("目标目录下已有同名文件夹");
        }
    }

    private static void requireAuthority() {
        if (!SessionIdentity.canManageSharedLibrary()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "当前账号只能浏览共享文件夹");
        }
    }

    private static ResponseStatusException conflict(String reason) {
        return new ResponseStatusException(HttpStatus.CONFLICT, reason);
    }
}
