package com.onlyoffice.report;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.onlyoffice.config.OnlyOfficeProperties;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.regex.Pattern;

/** 单实例本地报告库，原子替换状态，保留报告和签名档案在应用重启后可用。@author WangYunL */
@Repository
class ReportDataStore {
    private static final Pattern ID_PATTERN = Pattern.compile("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}");
    private final ObjectMapper json;
    private final Path reports;
    private final Path templates;
    private final Path doctors;

    ReportDataStore(OnlyOfficeProperties properties, ObjectMapper json) throws IOException {
        this.json = json;
        Path root = Files.createDirectories(properties.getStorageDirectory().toAbsolutePath().normalize().resolve("report-data"));
        reports = Files.createDirectories(root.resolve("reports"));
        templates = Files.createDirectories(root.resolve("templates"));
        doctors = Files.createDirectories(root.resolve("doctors"));
    }

    List<ReportRecords.Report> reports() throws IOException {
        return list(reports, ReportRecords.Report.class);
    }

    ReportRecords.Report report(String id) throws IOException {
        return require(reports, id, ReportRecords.Report.class, "报告不存在");
    }

    void save(ReportRecords.Report report) throws IOException {
        write(reports, report.id, report);
    }

    List<ReportRecords.Template> templates() throws IOException {
        return list(templates, ReportRecords.Template.class);
    }

    ReportRecords.Template template(String id) throws IOException {
        return require(templates, id, ReportRecords.Template.class, "报告模板不存在");
    }

    void save(ReportRecords.Template template) throws IOException {
        write(templates, template.id, template);
    }

    ReportRecords.Doctor doctor(String username) throws IOException {
        Path path = doctors.resolve(doctorId(username) + ".json");
        if (Files.notExists(path)) {
            return new ReportRecords.Doctor();
        }
        return json.readValue(path.toFile(), ReportRecords.Doctor.class);
    }

    void saveDoctor(String username, ReportRecords.Doctor doctor) throws IOException {
        write(doctors, doctorId(username), doctor);
    }

    private <T> List<T> list(Path directory, Class<T> type) throws IOException {
        List<T> values = new ArrayList<>();
        try (DirectoryStream<Path> files = Files.newDirectoryStream(directory, "*.json")) {
            for (Path file : files) {
                values.add(json.readValue(file.toFile(), type));
            }
        }
        return values;
    }

    private <T> T require(Path directory, String id, Class<T> type, String message) throws IOException {
        if (id == null || !ID_PATTERN.matcher(id).matches()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, message);
        }
        Path path = directory.resolve(id + ".json");
        if (Files.notExists(path)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, message);
        }
        return json.readValue(path.toFile(), type);
    }

    private void write(Path directory, String id, Object record) throws IOException {
        Path temp = Files.createTempFile(directory, ".report-", ".tmp");
        try {
            json.writeValue(temp.toFile(), record);
            Files.move(temp, directory.resolve(id + ".json"), StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static String doctorId(String username) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(username.getBytes(StandardCharsets.UTF_8));
    }
}
