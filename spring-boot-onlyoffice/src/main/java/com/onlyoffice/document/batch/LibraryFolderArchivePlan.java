package com.onlyoffice.document.batch;

import com.onlyoffice.document.folder.LibraryFolderStore;
import com.onlyoffice.document.folder.LibraryFolderTree;
import com.onlyoffice.document.storage.LocalDocumentStore;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** 将一次读取的共享目录和文件位置转换为 ZIP 内的相对路径。@author WangYunL */
final class LibraryFolderArchivePlan {
    private final Map<String, Directory> directories = new LinkedHashMap<>();
    private final Map<String, String> locations;
    private final String rootName;

    LibraryFolderArchivePlan(String id, List<LibraryFolderStore.Folder> folders, Map<String, String> locations, boolean includeChecksums) {
        this.locations = locations;
        LibraryFolderStore.Folder root = new LibraryFolderTree(folders).require(id);
        String safeRootName = new LibraryFolderZipNames().allocate(root.name, true);
        // 顶层清单使用约定名称，给可能同名的根目录分配不同名称。@author WangYunL
        rootName = includeChecksums && DocumentBatchArchive.CHECKSUMS.equalsIgnoreCase(safeRootName) ? "_" + safeRootName : safeRootName;
        directories.put(id, new Directory(rootName + "/"));
        Map<String, List<LibraryFolderStore.Folder>> children = folders.stream()
            .collect(Collectors.groupingBy(folder -> folder.parentId));
        Deque<String> pending = new ArrayDeque<>();
        pending.add(id);
        while (!pending.isEmpty()) {
            String parentId = pending.removeFirst();
            List<LibraryFolderStore.Folder> childFolders = children.get(parentId);
            if (childFolders == null) {
                continue;
            }
            Directory parent = directories.get(parentId);
            for (LibraryFolderStore.Folder child : childFolders) {
                if (!directories.containsKey(child.id)) {
                    String path = parent.path + parent.names.allocate(child.name, true) + "/";
                    directories.put(child.id, new Directory(path));
                    pending.addLast(child.id);
                }
            }
        }
    }

    List<String> directoryPaths() {
        return directories.values().stream().map(directory -> directory.path).collect(Collectors.toList());
    }

    String attachmentName() {
        return rootName + ".zip";
    }

    String filePath(LocalDocumentStore.Document file) {
        Directory directory = directories.get(locations.get(file.getId()));
        return directory == null ? null : directory.path + directory.names.allocate(file.getName(), false);
    }

    /** 同级子目录先占用名称，随后为同级文件分配剩余名称。@author WangYunL */
    private static final class Directory {
        private final String path;
        private final LibraryFolderZipNames names = new LibraryFolderZipNames();

        private Directory(String path) {
            this.path = path;
        }
    }
}
