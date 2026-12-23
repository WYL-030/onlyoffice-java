package com.onlyoffice.workbook.filter;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onlyoffice.document.storage.DocumentDigest;
import com.onlyoffice.security.SessionIdentity;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** 帐号级筛选预设的名称、并发版本与输出转换。@author WangYunL */
@Service
class WorkbookFilterPresetService {
    private static final int MAX_NAME = 48;
    private static final Pattern KEY = Pattern.compile("[0-9a-f]{64}");
    private final WorkbookFilterPresetStore store;
    private final ObjectMapper json;

    WorkbookFilterPresetService(WorkbookFilterPresetStore store, ObjectMapper json) {
        this.store = store;
        this.json = json;
    }

    List<Preset> list() throws IOException {
        List<Preset> presets = new ArrayList<>();
        for (WorkbookFilterPresetStore.Row row : store.list(owner())) {
            presets.add(read(row));
        }
        return presets;
    }

    Preset save(JsonNode request, boolean update) throws IOException {
        JsonNode rawName = request.path("name");
        String name = rawName.isTextual() ? rawName.textValue().trim() : "";
        if (name.isEmpty() || name.length() > MAX_NAME || name.chars().anyMatch(Character::isISOControl)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请输入 1 至 48 字的预设名称");
        }
        String settings = WorkbookFilterPresetSettings.read(request.path("preset"));
        String previousKey = update ? key(request) : null;
        long version = update ? version(request) : 0;
        WorkbookFilterPresetStore.Row row = new WorkbookFilterPresetStore.Row(
            DocumentDigest.sha256(name.toLowerCase(Locale.ROOT)), name, settings, Math.max(Instant.now().toEpochMilli(), version + 1));
        try {
            if (!store.save(owner(), row, previousKey, version)) {
                throw stale();
            }
        } catch (DuplicateKeyException duplicate) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "已有同名筛选预设");
        }
        return read(row);
    }

    void remove(JsonNode request) {
        if (!store.remove(owner(), key(request), version(request))) {
            throw stale();
        }
    }

    private Preset read(WorkbookFilterPresetStore.Row row) throws IOException {
        return new Preset(row, json.readTree(row.settings));
    }

    private static String owner() {
        return DocumentDigest.sha256(SessionIdentity.username());
    }

    private static String key(JsonNode request) {
        String key = request.path("key").asText();
        if (!KEY.matcher(key).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "筛选预设编号无效");
        }
        return key;
    }

    private static long version(JsonNode request) {
        JsonNode version = request.path("savedAt");
        if (!version.isIntegralNumber() || !version.canConvertToLong() || version.longValue() <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "筛选预设版本无效");
        }
        return version.longValue();
    }

    private static ResponseStatusException stale() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "筛选预设已变更，请刷新后重试");
    }

    /** 应用或管理所需的公共响应，不返回所属账号内部键。@author WangYunL */
    static final class Preset {
        public final String key;
        public final String name;
        public final long savedAt;
        public final JsonNode preset;

        Preset(WorkbookFilterPresetStore.Row row, JsonNode preset) {
            this.key = row.key;
            this.name = row.name;
            this.savedAt = row.savedAt;
            this.preset = preset;
        }
    }
}
