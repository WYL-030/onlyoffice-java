package com.onlyoffice.document.folder;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 在事务一致的目录集合上验证父级、循环和层级限制。@author WangYunL */
public final class LibraryFolderTree {
    public static final int MAX_DEPTH = 8;
    private static final int MAX_COUNT = 500;
    private final Map<String, LibraryFolderStore.Folder> byId;

    public LibraryFolderTree(List<LibraryFolderStore.Folder> folders) {
        byId = new HashMap<>(folders.size());
        for (LibraryFolderStore.Folder folder : folders) {
            byId.put(folder.id, folder);
        }
    }

    LibraryFolderStore.Folder find(String id) {
        return byId.get(id);
    }

    public LibraryFolderStore.Folder require(String id) {
        LibraryFolderStore.Folder folder = find(id);
        if (folder == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "文件夹不存在，请刷新目录");
        }
        return folder;
    }

    void requireDestination(String id) {
        if (!LibraryFolderStore.ROOT.equals(id)) {
            require(id);
        }
    }

    void checkCreate(String parent) {
        requireDestination(parent);
        if (byId.size() >= MAX_COUNT) {
            throw conflict("共享文件夹最多 500 个");
        }
        if (distance(parent, LibraryFolderStore.ROOT) >= MAX_DEPTH) {
            throw conflict("文件夹最多 8 层");
        }
    }

    /** 目录导入在同一事务中核对后续层数与数量，计划中的父目录也纳入目录树。@author WangYunL */
    void addPlanned(LibraryFolderStore.Folder folder) {
        byId.put(folder.id, folder);
    }

    void checkMove(String id, String parent) {
        requireDestination(parent);
        if (distance(parent, id) >= 0) {
            throw conflict("文件夹不能移动到自己或它的子文件夹");
        }
        int branch = 0;
        for (String candidate : byId.keySet()) {
            branch = Math.max(branch, distance(candidate, id));
        }
        if (distance(parent, LibraryFolderStore.ROOT) + 1 + branch > MAX_DEPTH) {
            throw conflict("移动后文件夹层级会超过 8 层");
        }
    }

    boolean hasChildren(String id) {
        return byId.values().stream().anyMatch(folder -> folder.parentId.equals(id));
    }

    /** 从根到当前目录生成路径，沿用目录树的层数和缺失父级保护。@author WangYunL */
    List<LibraryFolderStore.Folder> path(String id) {
        List<LibraryFolderStore.Folder> result = new ArrayList<>(MAX_DEPTH);
        String cursor = id;
        while (!LibraryFolderStore.ROOT.equals(cursor)) {
            if (result.size() >= MAX_DEPTH) {
                throw conflict("目录层级异常，请刷新目录");
            }
            LibraryFolderStore.Folder folder = require(cursor);
            result.add(folder);
            cursor = folder.parentId;
        }
        Collections.reverse(result);
        return result;
    }

    private int distance(String start, String ancestor) {
        String cursor = start;
        for (int depth = 0; depth <= MAX_DEPTH; depth++) {
            if (cursor.equals(ancestor)) {
                return depth;
            }
            if (LibraryFolderStore.ROOT.equals(cursor)) {
                return -1;
            }
            cursor = require(cursor).parentId;
        }
        throw conflict("目录层级异常，请刷新目录");
    }

    private static ResponseStatusException conflict(String reason) {
        return new ResponseStatusException(HttpStatus.CONFLICT, reason);
    }
}
