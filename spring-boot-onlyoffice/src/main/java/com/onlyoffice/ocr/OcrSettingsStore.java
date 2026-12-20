package com.onlyoffice.ocr;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.onlyoffice.config.OnlyOfficeProperties;
import org.springframework.stereotype.Repository;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** 将全工作台的引擎设置保存在现有数据目录，首次使用时采用 Tesseract。@author WangYunL */
@Repository
class OcrSettingsStore {
    private final ObjectMapper json;
    private final Path settings;

    OcrSettingsStore(OnlyOfficeProperties properties, ObjectMapper json) {
        this.json = json;
        settings = properties.getStorageDirectory().toAbsolutePath().normalize().resolve("settings/ocr.json");
    }

    OcrEngine read() throws IOException {
        return engine(readDocument());
    }

    JsonNode connection(OcrEngine engine) throws IOException {
        return connections().path(engine.id);
    }

    JsonNode connections() throws IOException {
        return readDocument().path("connections");
    }

    private ObjectNode readDocument() throws IOException {
        try (InputStream input = Files.newInputStream(settings)) {
            JsonNode saved = json.readTree(input);
            if (!(saved instanceof ObjectNode)) {
                throw new IOException("OCR 设置文件无效");
            }
            engine(saved);
            return (ObjectNode) saved;
        } catch (NoSuchFileException missing) {
            return json.createObjectNode().put("engine", OcrEngine.TESSERACT.id);
        }
    }

    private static OcrEngine engine(JsonNode saved) throws IOException {
        return OcrEngine.find(saved.path("engine").asText())
            .orElseThrow(() -> new IOException("OCR 引擎设置文件无效"));
    }

    /** 引擎与各服务独立更新，共用原有文件并保留旧数据及其他设置。@author WangYunL */
    synchronized void save(OcrEngine engine) throws IOException {
        write(readDocument().put("engine", engine.id));
    }

    synchronized void saveConnection(OcrEngine engine, OcrConnection connection) throws IOException {
        ObjectNode saved = readDocument();
        JsonNode current = saved.path("connections");
        if (!current.isMissingNode() && !(current instanceof ObjectNode)) {
            throw new IOException("OCR 服务设置文件无效");
        }
        ObjectNode connections = current.isMissingNode() ? saved.putObject("connections") : (ObjectNode) current;
        if (connection == null) {
            connections.remove(engine.id);
        } else {
            connections.set(engine.id, json.valueToTree(connection.describe()));
        }
        write(saved);
    }

    /** 先写入同目录暂存文件，再原子替换供识别任务读取。@author WangYunL */
    private void write(ObjectNode saved) throws IOException {
        Path directory = Files.createDirectories(settings.getParent());
        Path temporary = Files.createTempFile(directory, ".ocr-", ".tmp");
        try {
            json.writeValue(temporary.toFile(), saved);
            Files.move(temporary, settings, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
