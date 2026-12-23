package com.onlyoffice.document.metadata;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.web.DownloadResponses;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Semaphore;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.servlet.http.HttpServletResponse;

/** 逐件验证和生成副本，归档只收录成功文件及处理清单。@author WangYunL */
@Service
class OfficePropertiesBatchService {
    private static final int MAX_FILES = 20;
    private static final long MAX_BYTES = 160L * 1024 * 1024;
    private static final Pattern DIGEST = Pattern.compile("[a-f0-9]{64}");
    private final OfficePropertiesService properties;
    private final ObjectMapper json;
    private final Semaphore processing = new Semaphore(1);

    OfficePropertiesBatchService(OfficePropertiesService properties, ObjectMapper json) {
        this.properties = properties;
        this.json = json;
    }

    void download(JsonNode request, HttpServletResponse response) throws IOException {
        List<Input> files = inputs(request.path("files"));
        Set<String> fields = OfficePropertiesService.selected(request.path("fields"));
        if (!processing.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "另有属性清理归档正在生成");
        }
        try {
            Path archive = Files.createTempFile("office-properties-batch-", ".zip");
            try {
                int count = createArchive(archive, files, fields);
                response.setHeader("X-Office-Cleaned-Files", Integer.toString(count));
                response.setHeader("X-Office-Skipped-Files", Integer.toString(files.size() - count));
                DownloadResponses.sendAttachment(response, "Office-属性清理副本.zip", "application/zip", archive);
            } finally {
                Files.deleteIfExists(archive);
            }
        } finally {
            processing.release();
        }
    }

    private int createArchive(Path archive, List<Input> files, Set<String> fields) throws IOException {
        List<Outcome> outcomes = new ArrayList<>(files.size());
        int count = 0;
        long bytes = 0;
        try (OutputStream raw = Files.newOutputStream(archive); ZipOutputStream zip = new ZipOutputStream(raw)) {
            // 内层 Office 文件自身为 ZIP，外层无需重复压缩。@author WangYunL
            zip.setLevel(0);
            for (Input file : files) {
                try (OfficePropertiesService.Copy copy = prepare(file, fields, outcomes)) {
                    if (copy == null) {
                        continue;
                    }
                    long size = Files.size(copy.path);
                    if (size > MAX_BYTES - bytes) {
                        outcomes.add(new Outcome(file.id, null, "本次归档空间不足，请分批下载"));
                        continue;
                    }
                    String name = (outcomes.size() + 1) + "-" + copy.name.replace('/', '_').replace('\\', '_');
                    zip.putNextEntry(new ZipEntry(name));
                    Files.copy(copy.path, zip);
                    zip.closeEntry();
                    outcomes.add(new Outcome(file.id, name, "已生成"));
                    bytes += size;
                    count++;
                }
            }
            zip.putNextEntry(new ZipEntry("处理清单.json"));
            zip.write(json.writerWithDefaultPrettyPrinter().writeValueAsBytes(outcomes));
            zip.closeEntry();
        }
        return count;
    }

    private OfficePropertiesService.Copy prepare(Input file, Set<String> fields, List<Outcome> outcomes) {
        try {
            return properties.createCopy(file.id, file.revision, fields);
        } catch (ResponseStatusException failure) {
            outcomes.add(new Outcome(file.id, null, reason(failure)));
        } catch (IOException failure) {
            outcomes.add(new Outcome(file.id, null, "无法生成或核对该文件的清理副本"));
        }
        return null;
    }

    private static String reason(ResponseStatusException failure) {
        HttpStatus status = failure.getStatus();
        if (status == HttpStatus.FORBIDDEN || status == HttpStatus.NOT_FOUND) {
            return "文件已移除或当前账号无读取权限";
        }
        return failure.getReason();
    }

    private static List<Input> inputs(JsonNode array) {
        if (!array.isArray() || array.size() < 1 || array.size() > MAX_FILES) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "每批请选择 1 至 20 个已检查文件");
        }
        Set<String> seen = new HashSet<>(MAX_FILES);
        List<Input> inputs = new ArrayList<>(array.size());
        for (JsonNode node : array) {
            String id = node.path("id").asText();
            String revision = node.path("revision").asText();
            if (!LocalDocumentStore.validId(id) || !seen.add(id) || !DIGEST.matcher(revision).matches()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "文件标识、检查版本或批次选择无效");
            }
            inputs.add(new Input(id, revision));
        }
        return inputs;
    }

    /** 文件身份和字节版本来自同一次检查。@author WangYunL */
    private static final class Input {
        private final String id;
        private final String revision;

        private Input(String id, String revision) {
            this.id = id;
            this.revision = revision;
        }
    }

    /** 归档清单仅包含处理结果和已获授权的产物名称。@author WangYunL */
    static final class Outcome {
        public final String id;
        public final String entry;
        public final String status;

        Outcome(String id, String entry, String status) {
            this.id = id;
            this.entry = entry;
            this.status = status;
        }
    }
}
