package com.onlyoffice.document.folder;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 一次事务准备本地目录树，文件内容随后沿用已有的目录上传接口。@author WangYunL */
@Service
class LibraryFolderTreeUpload {
    private final LibraryFolderStore folders;

    LibraryFolderTreeUpload(LibraryFolderStore folders) {
        this.folders = folders;
    }

    Destination prepare(JsonNode body) {
        LibraryFolderIntakeService.requireAuthority();
        LibraryFolderUploadPaths request = new LibraryFolderUploadPaths(body);
        return folders.locked(() -> {
            Plan plan = new Plan(folders.folders(), request.parentId);
            Destination destination = plan.resolve(request.paths);
            for (LibraryFolderStore.Folder folder : plan.created) {
                folders.create(folder.id, folder.parentId, folder.name, LibraryFolderRequests.nameKey(folder.name));
            }
            return destination;
        });
    }

    /** 在现有目录树上预分配各路径，复用已有同名目录并校验全部新增项。@author WangYunL */
    private static final class Plan {
        private final LibraryFolderTree tree;
        private final String parent;
        private final Map<String, String> ids = new HashMap<>();
        private final Map<String, String> localNames = new HashMap<>();
        private final List<LibraryFolderStore.Folder> created = new ArrayList<>();

        private Plan(List<LibraryFolderStore.Folder> existing, String parent) {
            tree = new LibraryFolderTree(existing);
            tree.requireDestination(parent);
            this.parent = parent;
            for (LibraryFolderStore.Folder folder : existing) {
                ids.put(key(folder.parentId, folder.name), folder.id);
            }
        }

        private Destination resolve(List<List<String>> paths) {
            List<String> directoryIds = new ArrayList<>(paths.size());
            for (List<String> path : paths) {
                String id = parent;
                for (String name : path) {
                    id = ensure(id, name);
                }
                directoryIds.add(id);
            }
            String root = ids.get(key(parent, paths.get(0).get(0)));
            return new Destination(root, directoryIds);
        }

        private String ensure(String parentId, String name) {
            String key = key(parentId, name);
            String earlier = localNames.putIfAbsent(key, name);
            if (earlier != null && !earlier.equals(name)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "所选文件夹包含名称等价的不同子目录，请改名后重试");
            }
            String existing = ids.get(key);
            if (existing != null) {
                return existing;
            }
            tree.checkCreate(parentId);
            String id = UUID.randomUUID().toString();
            LibraryFolderStore.Folder folder = new LibraryFolderStore.Folder(id, parentId, name, 0L);
            tree.addPlanned(folder);
            created.add(folder);
            ids.put(key, id);
            return id;
        }

        private static String key(String parentId, String name) {
            return parentId + '\n' + LibraryFolderRequests.nameKey(name);
        }
    }

    /** 返回本地文件夹根标识和与请求路径同顺序的远端目录标识。@author WangYunL */
    static final class Destination {
        public final String rootFolderId;
        public final List<String> folderIds;

        private Destination(String rootFolderId, List<String> folderIds) {
            this.rootFolderId = rootFolderId;
            this.folderIds = folderIds;
        }
    }
}
