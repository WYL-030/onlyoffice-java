package com.onlyoffice.document.view;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onlyoffice.document.storage.DocumentDigest;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.security.SessionIdentity;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** 管理每个账号的常用视图，保存筛选条件而非文件结果。@author WangYunL */
@Service
class LibrarySavedViews {
    private static final int MAX_NAME = 48;
    private static final int MAX_VIEWS = 20;
    private final LibrarySavedViewStore store;
    private final ObjectMapper json;

    LibrarySavedViews(LibrarySavedViewStore store, ObjectMapper json) {
        this.store = store;
        this.json = json;
    }

    List<View> list() throws IOException {
        List<View> result = new ArrayList<>();
        for (LibrarySavedViewStore.Row row : store.list(user())) {
            result.add(new View(row.id, row.name, LibrarySavedViewSettings.read(json.readTree(row.settings))));
        }
        return result;
    }

    synchronized View create(JsonNode input) throws IOException {
        String name = LibrarySavedViewSettings.text(input.path("name"), MAX_NAME);
        if (name.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请输入视图名称");
        }
        LibrarySavedViewSettings settings = LibrarySavedViewSettings.read(input.path("settings"));
        String user = user();
        if (store.count(user) >= MAX_VIEWS) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "每个账号最多保存 20 个视图");
        }
        String id = UUID.randomUUID().toString();
        String key = DocumentDigest.sha256(Normalizer.normalize(name, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT));
        try {
            store.insert(user, new LibrarySavedViewStore.Row(id, name, json.writeValueAsString(settings)), key);
        } catch (DuplicateKeyException failure) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "已有同名视图，请换一个名称");
        }
        return new View(id, name, settings);
    }

    void remove(String id) {
        if (!LocalDocumentStore.validId(id)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "视图标识无效");
        }
        store.remove(user(), id);
    }

    private static String user() {
        return DocumentDigest.sha256(SessionIdentity.username());
    }

    /** 视图只公开名称、标识和筛选条件。@author WangYunL */
    static final class View {
        public final String id;
        public final String name;
        public final LibrarySavedViewSettings settings;

        private View(String id, String name, LibrarySavedViewSettings settings) {
            this.id = id;
            this.name = name;
            this.settings = settings;
        }
    }
}
