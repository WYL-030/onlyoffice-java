package com.onlyoffice.workbook.print;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.onlyoffice.document.storage.DocumentDigest;
import com.onlyoffice.security.SessionIdentity;
import com.onlyoffice.workbook.inspection.WorkbookFormulaInspectionService;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** 校验当前工作簿和打印选项，预设按登录账号隔离。@author WangYunL */
@Service
class WorkbookPrintPresetService {
    private static final int MAX_NAME_LENGTH = 48;
    private static final int MAX_BYTES = 4000;
    private static final String SHEET = "sheet";
    private static final String SHEETS = "sheets";
    private static final String OVERRIDES = "overrides";
    private static final String OPTIONS = "options";
    private static final String SAVED_AT = "savedAt";
    /** 计划中同时保留每张表的两轴临时打印标题。@author WangYunL */
    private static final String[] SETTINGS = {SHEET, "range", "paper", "orientation", "scaling", "repeatRows", "repeatColumns"};
    private static final Pattern KEY = Pattern.compile("[0-9a-f]{64}");
    private final WorkbookFormulaInspectionService inspection;
    private final WorkbookPrintPresetStore store;
    private final ObjectMapper json;

    WorkbookPrintPresetService(WorkbookFormulaInspectionService inspection, WorkbookPrintPresetStore store, ObjectMapper json) {
        this.inspection = inspection;
        this.store = store;
        this.json = json;
    }

    List<Preset> list(String id) throws IOException {
        inspection.requirePrintPresetAccess(id);
        List<Preset> result = new ArrayList<>();
        for (WorkbookPrintPresetStore.Row row : store.list(user(), id)) {
            result.add(publicPreset(row));
        }
        return result;
    }

    Preset save(String id, JsonNode request) throws IOException {
        String name = readName(request);
        String settings = readOptions(id, request);
        String user = user();
        String key = nameKey(name);
        WorkbookPrintPresetStore.Row row = new WorkbookPrintPresetStore.Row(key, name, settings, Instant.now().toEpochMilli());
        try {
            store.insert(user, id, row);
            return publicPreset(row);
        } catch (DuplicateKeyException duplicate) {
            WorkbookPrintPresetStore.Row previous = store.find(user, id, key);
            if (previous != null && previous.settings.equals(settings)) {
                return publicPreset(previous);
            }
            throw duplicateName();
        }
    }

    /** 改名和更新配置使用原编号与保存时间，避免旧页面覆盖新设置。@author WangYunL */
    Preset update(String id, JsonNode request) throws IOException {
        inspection.requirePrintPresetAccess(id);
        String key = readKey(request);
        long savedAt = readVersion(request.path(SAVED_AT));
        String user = user();
        WorkbookPrintPresetStore.Row previous = store.find(user, id, key);
        if (previous == null || previous.savedAt != savedAt) {
            throw stalePreset();
        }
        String name = readName(request);
        String settings = request.has(OPTIONS) ? readOptions(id, request) : previous.settings;
        long nextTime = Math.max(Instant.now().toEpochMilli(), previous.savedAt + 1);
        WorkbookPrintPresetStore.Row row = new WorkbookPrintPresetStore.Row(nameKey(name), name, settings, nextTime);
        try {
            if (!store.update(user, id, previous, row)) {
                throw stalePreset();
            }
            return publicPreset(row);
        } catch (DuplicateKeyException duplicate) {
            throw duplicateName();
        }
    }

    void remove(String id, JsonNode request) throws IOException {
        inspection.requirePrintPresetAccess(id);
        String key = readKey(request);
        if (request.has(SAVED_AT)) {
            if (!store.removeVersion(user(), id, key, readVersion(request.path(SAVED_AT)))) {
                throw stalePreset();
            }
        } else {
            store.remove(user(), id, key);
        }
    }

    private static String readName(JsonNode request) {
        String name = request.path("name").asText("").trim();
        if (name.isEmpty() || name.length() > MAX_NAME_LENGTH || name.chars().anyMatch(Character::isISOControl)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请输入 1 至 48 字的预设名称");
        }
        return name;
    }

    private String readOptions(String id, JsonNode request) throws IOException {
        JsonNode options = request.path(OPTIONS);
        List<WorkbookPrintBatchSources.Selection> selection = WorkbookPrintLayoutCopy.readSelection(options);
        inspection.validatePrintPreset(id, request.path("revision").asText(), selection);
        String settings = normalizedOptions(options).toString();
        if (settings.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "预设配置过长，请减少所选工作表");
        }
        return settings;
    }

    private static String readKey(JsonNode request) {
        String key = request.path("key").asText("");
        if (!KEY.matcher(key).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "打印预设编号无效");
        }
        return key;
    }

    private static long readVersion(JsonNode savedAt) {
        if (!savedAt.isIntegralNumber() || !savedAt.canConvertToLong() || savedAt.asLong() <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "缺少打印预设的保存版本");
        }
        return savedAt.asLong();
    }

    private static String nameKey(String name) {
        return DocumentDigest.sha256(name.toLowerCase(Locale.ROOT));
    }

    private static ResponseStatusException stalePreset() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "打印预设已变更，请刷新预设后重试");
    }

    private static ResponseStatusException duplicateName() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "已有同名打印预设，请使用另一个名称");
    }

    /** 只持久化打印入口认可的字段，不保存文档内容和当前版本。@author WangYunL */
    private ObjectNode normalizedOptions(JsonNode options) {
        if (!options.has(SHEETS)) {
            return knownSettings(options);
        }
        ObjectNode output = json.createObjectNode();
        output.set(SHEETS, options.path(SHEETS));
        if (options.has(OVERRIDES)) {
            ArrayNode overrides = output.putArray(OVERRIDES);
            for (JsonNode entry : options.path(OVERRIDES)) {
                overrides.add(knownSettings(entry));
            }
        }
        return output;
    }

    private ObjectNode knownSettings(JsonNode options) {
        ObjectNode output = json.createObjectNode();
        for (String key : SETTINGS) {
            if (options.has(key)) {
                output.set(key, options.get(key));
            }
        }
        return output;
    }

    private Preset publicPreset(WorkbookPrintPresetStore.Row row) throws IOException {
        return new Preset(row.key, row.name, json.readTree(row.settings), row.savedAt);
    }

    private static String user() {
        return DocumentDigest.sha256(SessionIdentity.username());
    }

    /** 预设只提供恢复选项所需的名称、时间和打印参数。@author WangYunL */
    static final class Preset {
        public final String key;
        public final String name;
        public final JsonNode options;
        public final long savedAt;

        private Preset(String key, String name, JsonNode options, long savedAt) {
            this.key = key;
            this.name = name;
            this.options = options;
            this.savedAt = savedAt;
        }
    }
}
