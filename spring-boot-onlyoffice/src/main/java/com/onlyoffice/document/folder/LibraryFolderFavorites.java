package com.onlyoffice.document.folder;

import com.onlyoffice.document.activity.DocumentActivityStore;
import com.onlyoffice.security.SessionIdentity;

import org.springframework.stereotype.Service;

import java.util.List;

/** 个人目录收藏使用当前账号，保存时与移动及移除目录共用事务锁。@author WangYunL */
@Service
class LibraryFolderFavorites {
    private final LibraryFolderStore folders;
    private final LibraryFolderFavoriteStore favorites;

    LibraryFolderFavorites(LibraryFolderStore folders, LibraryFolderFavoriteStore favorites) {
        this.folders = folders;
        this.favorites = favorites;
    }

    List<String> list() {
        return favorites.list(accountKey());
    }

    void set(String id, boolean favorite) {
        String user = accountKey();
        folders.locked(() -> {
            if (favorite) {
                new LibraryFolderTree(folders.folders()).require(id);
                favorites.favorite(user, id);
            } else {
                favorites.remove(user, id);
            }
            return null;
        });
    }

    private static String accountKey() {
        return DocumentActivityStore.accountKey(SessionIdentity.username());
    }
}
