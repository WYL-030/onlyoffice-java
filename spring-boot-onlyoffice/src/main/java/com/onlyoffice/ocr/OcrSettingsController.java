package com.onlyoffice.ocr;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.security.SessionIdentity;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/** 登录用户读取 OCR 引擎，管理员和本机工作区身份维护系统设置。@author WangYunL */
@RestController
@RequestMapping("/api/system-settings/ocr")
class OcrSettingsController {
    private final OcrSettingsStore settings;
    private final OcrConnections connections;
    private final XiaomiOcrClient xiaomi;
    private final MineruOcrClient mineru;
    private final PaddleOcrClient paddle;

    OcrSettingsController(OcrSettingsStore settings, OcrConnections connections, XiaomiOcrClient xiaomi,
                          MineruOcrClient mineru, PaddleOcrClient paddle) {
        this.settings = settings;
        this.connections = connections;
        this.xiaomi = xiaomi;
        this.mineru = mineru;
        this.paddle = paddle;
    }

    @GetMapping
    Map<String, Object> read() throws IOException {
        return describe(settings.read());
    }

    @PostMapping
    Map<String, Object> save(@RequestBody JsonNode request) throws IOException {
        requireAccess();
        OcrEngine engine = OcrEngine.find(request.path("engine").asText())
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择有效的 OCR 引擎"));
        settings.save(engine);
        return describe(engine);
    }

    @PostMapping("/check-xiaomi")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void checkXiaomi(@RequestBody(required = false) JsonNode draft) {
        requireAccess();
        check(OcrEngine.XIAOMI, draft);
    }

    /** 仅管理员可检查内网 MinerU 服务及 Basic 档位。@author WangYunL */
    @PostMapping("/check-mineru")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void checkMineru(@RequestBody(required = false) JsonNode draft) {
        requireAccess();
        check(OcrEngine.MINERU, draft);
    }

    /** 沿用系统设置权限，检查部署的 PaddleOCR 服务。@author WangYunL */
    @PostMapping("/check-paddle")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void checkPaddle(@RequestBody(required = false) JsonNode draft) {
        requireAccess();
        check(OcrEngine.PADDLE, draft);
    }

    /** 通过服务检查后才替换指定引擎的连接覆盖，保留现有默认引擎。@author WangYunL */
    @PostMapping("/connections/{id}")
    Map<String, Object> saveConnection(@PathVariable String id, @RequestBody JsonNode draft) throws IOException {
        requireAccess();
        OcrEngine engine = serviceEngine(id);
        OcrConnection candidate = connections.candidate(engine, draft);
        check(engine, candidate);
        settings.saveConnection(engine, candidate);
        return read();
    }

    @PostMapping("/connections/{id}/reset")
    Map<String, Object> resetConnection(@PathVariable String id) throws IOException {
        requireAccess();
        settings.saveConnection(serviceEngine(id), null);
        return read();
    }

    private void check(OcrEngine engine, JsonNode draft) {
        check(engine, draft == null ? connections.resolve(engine) : connections.candidate(engine, draft));
    }

    private void check(OcrEngine engine, OcrConnection connection) {
        switch (engine) {
            case XIAOMI:
                xiaomi.requireModel(connection);
                break;
            case MINERU:
                mineru.requireBasic(connection);
                break;
            case PADDLE:
                paddle.requireAvailable(connection);
                break;
            default:
                throw OcrConnection.invalid("请选择支持连接配置的 OCR 引擎");
        }
    }

    private static OcrEngine serviceEngine(String id) {
        return OcrEngine.find(id).filter(engine -> engine != OcrEngine.TESSERACT)
            .orElseThrow(() -> OcrConnection.invalid("请选择支持连接配置的 OCR 引擎"));
    }

    private Map<String, Object> describe(OcrEngine engine) throws IOException {
        boolean editable = SessionIdentity.canManageSystemSettings();
        Map<String, Object> result = new LinkedHashMap<>(3);
        result.put("engine", engine.id);
        result.put("editable", editable);
        if (editable) {
            result.put("connections", connections.describe());
        }
        return result;
    }

    private static void requireAccess() {
        if (!SessionIdentity.canManageSystemSettings()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "当前账号没有维护系统设置的权限");
        }
    }
}
