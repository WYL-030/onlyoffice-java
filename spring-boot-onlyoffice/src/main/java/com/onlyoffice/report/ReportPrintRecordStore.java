package com.onlyoffice.report;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.onlyoffice.config.OnlyOfficeProperties;
import org.springframework.stereotype.Repository;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.Objects;

/** 按报告、请求号存储人工确认事实，保留旧版记录供后续核对。@author WangYunL */
@Repository
class ReportPrintRecordStore {
    private final Path root;
    private final ObjectMapper json;

    ReportPrintRecordStore(OnlyOfficeProperties properties, ObjectMapper json) throws IOException {
        this.root = Files.createDirectories(properties.getStorageDirectory().toAbsolutePath().normalize()
            .resolve("report-data").resolve("prints"));
        this.json = json;
    }

    Record find(String reportId, String requestId) throws IOException {
        Path path = root.resolve(reportId).resolve(requestId + ".json");
        return Files.exists(path) ? json.readValue(path.toFile(), Record.class) : null;
    }

    /** 查询与当前正式文件及业务版本匹配的最近一次打印。@author WangYunL */
    Record latest(String reportId, String fileId, int reportVersionNo) throws IOException {
        Path directory = root.resolve(reportId);
        if (Files.notExists(directory)) {
            return null;
        }
        Record latest = null;
        try (DirectoryStream<Path> files = Files.newDirectoryStream(directory, "*.json")) {
            for (Path file : files) {
                Record record = json.readValue(file.toFile(), Record.class);
                boolean isNewer = latest == null || record.confirmedAt.isAfter(latest.confirmedAt);
                if (record.matches(fileId, reportVersionNo) && isNewer) {
                    latest = record;
                }
            }
        }
        return latest;
    }

    /** 同目录完整落盘后发布记录；调用方持有报告数据锁。@author WangYunL */
    void save(Record record) throws IOException {
        Path directory = Files.createDirectories(root.resolve(record.reportId));
        Path temporary = Files.createTempFile(directory, ".confirmation-", ".tmp");
        try {
            json.writeValue(temporary.toFile(), record);
            Files.move(temporary, directory.resolve(record.requestId + ".json"), StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    /** 持久化操作者登录账号，当前姓名由读端补齐。@author WangYunL */
    static final class Record {
        public String reportId;
        public String fileId;
        public int reportVersionNo;
        public String requestId;
        public String operator;
        public Instant confirmedAt;

        boolean matches(String fileId, int reportVersionNo) {
            return Objects.equals(this.fileId, fileId) && this.reportVersionNo == reportVersionNo;
        }
    }
}
