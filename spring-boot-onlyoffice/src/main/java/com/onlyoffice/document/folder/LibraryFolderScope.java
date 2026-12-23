package com.onlyoffice.document.folder;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** 同一批读取的目录分支和文件归属，供正文检索与目录清单复用。@author WangYunL */
public final class LibraryFolderScope {
    private final Map<String, String> paths = new LinkedHashMap<>();
    private final List<LibraryFolderStore.Folder> folders;
    private final Map<String, String> locations;
    private final String name;

    LibraryFolderScope(String id, boolean includeChildren, List<LibraryFolderStore.Folder> folders, Map<String, String> locations) {
        this.folders = folders;
        this.locations = locations;
        if (LibraryFolderStore.ROOT.equals(id)) {
            name = "未归档";
            paths.put(id, name);
            return;
        }
        LibraryFolderTree tree = new LibraryFolderTree(folders);
        name = tree.require(id).name;
        paths.put(id, label(tree.path(id)));
        if (includeChildren) {
            for (LibraryFolderStore.Folder folder : folders) {
                if (!id.equals(folder.id)) {
                    List<LibraryFolderStore.Folder> path = tree.path(folder.id);
                    if (path.stream().anyMatch(part -> id.equals(part.id))) {
                        paths.put(folder.id, label(path));
                    }
                }
            }
        }
    }

    public String pathFor(String fileId) {
        return folderPath(folderFor(fileId));
    }

    String folderFor(String fileId) {
        return locations.getOrDefault(fileId, LibraryFolderStore.ROOT);
    }

    public String folderPath(String folderId) {
        return paths.get(folderId);
    }

    String name() {
        return name;
    }

    List<LibraryFolderStore.Folder> directories() {
        return folders.stream().filter(folder -> paths.containsKey(folder.id)).collect(Collectors.toList());
    }

    private static String label(List<LibraryFolderStore.Folder> path) {
        return path.stream().map(folder -> folder.name).collect(Collectors.joining(" / "));
    }
}
