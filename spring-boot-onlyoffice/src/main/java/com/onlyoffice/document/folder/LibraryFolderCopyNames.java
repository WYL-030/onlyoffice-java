package com.onlyoffice.document.folder;

import com.onlyoffice.document.storage.LocalDocumentStore;

import java.util.HashSet;
import java.util.Set;

/** 批量副本在目标目录内按原扩展名和完整的 Unicode 字符分配唯一名称。@author WangYunL */
final class LibraryFolderCopyNames {
    private final Set<String> reserved = new HashSet<>();

    void reserve(String name) {
        reserved.add(LibraryFolderRequests.nameKey(name));
    }

    String allocate(String original) {
        String name = original;
        for (int number = 2; !reserved.add(LibraryFolderRequests.nameKey(name)); number++) {
            int dot = original.lastIndexOf('.');
            String extension = original.substring(dot);
            String suffix = " (" + number + ")" + extension;
            int end = Math.min(dot, LocalDocumentStore.MAX_FILENAME_LENGTH - suffix.length());
            if (end > 0 && Character.isHighSurrogate(original.charAt(end - 1))) {
                end--;
            }
            String stem = original.substring(0, end).trim();
            name = (stem.isEmpty() ? "副本" : stem) + suffix;
        }
        return name;
    }
}
