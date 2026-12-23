package com.onlyoffice.document.search;

import com.onlyoffice.document.DocumentLibraryQuery;
import com.onlyoffice.document.folder.LibraryFolderScope;
import com.onlyoffice.document.folder.LibraryFolderService;
import com.onlyoffice.document.folder.LibraryFolderStore;
import com.onlyoffice.document.storage.DocumentDigest;
import com.onlyoffice.document.storage.LocalDocumentStore;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.stream.Collectors;

/** 对可见的普通文件按大小筛选，再按不可变快照摘要查重。@author WangYunL */
@Service
class DocumentDuplicateScanner {
    private static final long MAX_SCAN_BYTES = 512L * 1024 * 1024;
    private final DocumentLibraryQuery library;
    private final LocalDocumentStore store;
    private final LibraryFolderService folders;
    private final Semaphore scanning = new Semaphore(1);

    DocumentDuplicateScanner(DocumentLibraryQuery library, LocalDocumentStore store, LibraryFolderService folders) {
        this.library = library;
        this.store = store;
        this.folders = folders;
    }

    Result scan(DocumentDuplicateScope scope) throws IOException {
        if (!scanning.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "已有重复文件检查正在运行");
        }
        try {
            LibraryFolderScope directory = directory(scope);
            List<LocalDocumentStore.Document> files = ordinary(scope, directory);
            if (!scope.fileIds.isEmpty() && files.size() != scope.fileIds.size()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "部分所选文件已不在可检查的文件库中，请重新选择");
            }
            Map<Long, List<LocalDocumentStore.Document>> sizes = files.stream()
                .collect(Collectors.groupingBy(LocalDocumentStore.Document::getSize, LinkedHashMap::new, Collectors.toList()));
            Result result = new Result(files.size(), scopeLabel(scope, directory));
            Map<String, Item> verified = new LinkedHashMap<>();
            for (List<LocalDocumentStore.Document> candidates : sizes.values()) {
                if (candidates.size() > 1) {
                    collect(candidates, result, verified);
                }
            }
            recheck(result, files, verified, scope);
            return result;
        } finally {
            scanning.release();
        }
    }

    private LibraryFolderScope directory(DocumentDuplicateScope scope) {
        return scope.folderId == null ? null : folders.readScope(scope.folderId, scope.includeChildren);
    }

    private static String scopeLabel(DocumentDuplicateScope scope, LibraryFolderScope directory) {
        if (directory != null) {
            String suffix = scope.includeChildren && !LibraryFolderStore.ROOT.equals(scope.folderId) ? "（含子目录）" : "";
            return directory.folderPath(scope.folderId) + suffix;
        }
        return scope.fileIds.isEmpty() ? "全部文件" : "已勾选文件";
    }

    /** 在原有可管理文件范围内求交集，客户端指定路径或 ID 不扩大权限。@author WangYunL */
    private List<LocalDocumentStore.Document> ordinary(DocumentDuplicateScope scope, LibraryFolderScope directory) throws IOException {
        return library.entries().stream().filter(entry -> entry.fileManagementAllowed).map(entry -> entry.document)
            .filter(file -> scope.fileIds.isEmpty() || scope.fileIds.contains(file.getId()))
            .filter(file -> directory == null || directory.pathFor(file.getId()) != null)
            .sorted(Comparator.comparing(LocalDocumentStore.Document::getSize).thenComparing(LocalDocumentStore.Document::getId))
            .collect(Collectors.toList());
    }

    private void collect(List<LocalDocumentStore.Document> candidates, Result result, Map<String, Item> verified) {
        for (LocalDocumentStore.Document file : candidates) {
            result.candidates++;
            if (file.getSize() > MAX_SCAN_BYTES - result.bytesRead) {
                result.skipped++;
                continue;
            }
            try {
                String digest = fingerprint(file, result);
                verified.put(file.getId(), new Item(file, digest));
                result.checked++;
            } catch (IOException | ResponseStatusException changed) {
                result.skipped++;
            }
        }
    }

    private String fingerprint(LocalDocumentStore.Document file, Result result) throws IOException {
        Path snapshot = store.snapshot(file, UUID.randomUUID().toString().replace("-", ""));
        try {
            long size = Files.size(snapshot);
            if (size != file.getSize() || size > MAX_SCAN_BYTES - result.bytesRead) {
                throw new IOException("文件大小已变更或超出扫描预算");
            }
            result.bytesRead += size;
            return DocumentDigest.sha256(snapshot);
        } finally {
            Files.deleteIfExists(snapshot);
        }
    }

    /** 返回前重新校验可见范围和版本，避免把检查期间变更的文件列为重复项。@author WangYunL */
    private void recheck(Result result, List<LocalDocumentStore.Document> files, Map<String, Item> verified, DocumentDuplicateScope scope)
        throws IOException {
        Map<String, LocalDocumentStore.Document> latest = ordinary(scope, directory(scope)).stream()
            .collect(Collectors.toMap(LocalDocumentStore.Document::getId, file -> file));
        int before = verified.size();
        verified.values().removeIf(item -> !item.matches(latest.get(item.id)));
        int changed = before - verified.size();
        result.checked -= changed;
        result.skipped += changed;
        verified.values().stream().collect(Collectors.groupingBy(item -> item.digest, LinkedHashMap::new, Collectors.toList()))
            .values().stream().filter(group -> group.size() > 1).forEach(result.groups::add);
        Map<String, List<Item>> names = new LinkedHashMap<>();
        for (LocalDocumentStore.Document file : files) {
            Item item = verified.getOrDefault(file.getId(), new Item(file, null));
            if (item.matches(latest.get(item.id))) {
                names.computeIfAbsent(item.name.toLowerCase(Locale.ROOT), key -> new ArrayList<>()).add(item);
            }
        }
        names.values().stream().filter(DocumentDuplicateScanner::differentContent).forEach(group -> {
            group.sort(Comparator.comparing((Item item) -> item.updatedAt).thenComparing(item -> item.id));
            result.sameNameGroups.add(group);
        });
    }

    /** 不同长度直接证明存在异版，同长度则至少需要两个不同的有效摘要。@author WangYunL */
    private static boolean differentContent(List<Item> group) {
        return group.stream().mapToLong(item -> item.size).distinct().limit(2).count() > 1
            || group.stream().map(item -> item.digest).filter(Objects::nonNull).distinct().limit(2).count() > 1;
    }

    /** 返回检查覆盖范围和经过复核的重复组。@author WangYunL */
    static final class Result {
        public final int total;
        public final String scopeLabel;
        public int candidates;
        public int checked;
        public int skipped;
        public final List<List<Item>> groups = new ArrayList<>();
        public final List<List<Item>> sameNameGroups = new ArrayList<>();
        private long bytesRead;

        Result(int total, String scopeLabel) {
            this.total = total;
            this.scopeLabel = scopeLabel;
        }
    }

    /** 只返回用于浏览的文件信息，摘要留在服务端。@author WangYunL */
    static final class Item {
        public final String id;
        public final String name;
        public final long size;
        public final Instant updatedAt;
        public final String fileType;
        private final String digest;

        Item(LocalDocumentStore.Document file, String digest) {
            id = file.getId();
            name = file.getName();
            size = file.getSize();
            updatedAt = file.getUpdatedAt();
            fileType = file.getFileType();
            this.digest = digest;
        }

        boolean matches(LocalDocumentStore.Document file) {
            return file != null && name.equals(file.getName()) && size == file.getSize() && updatedAt.equals(file.getUpdatedAt());
        }
    }
}
