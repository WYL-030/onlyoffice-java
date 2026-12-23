package com.onlyoffice.document.template;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onlyoffice.config.OnlyOfficeProperties;
import com.onlyoffice.conversion.ConversionService;
import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.security.SessionIdentity;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** 按一批已核对的数据渲染 Word，独立文件在校验完整性后发布。@author WangYunL */
@Service
class TemplateMergeService {
    private static final long MAX_TEMPLATE_BYTES = 16 * 1024L * 1024;
    private static final long MAX_BATCH_BYTES = 144 * 1024L * 1024;
    private static final String CSV_FORMULA_PREFIXES = "=+-@";
    private final DocumentTemplateLibrary templates;
    private final LocalDocumentStore documents;
    private final OnlyOfficeProperties properties;
    private final ObjectMapper json;
    private final ConversionService conversion;
    private final Semaphore publish = new Semaphore(1);

    TemplateMergeService(DocumentTemplateLibrary templates, LocalDocumentStore documents,
                         OnlyOfficeProperties properties, ObjectMapper json, ConversionService conversion) {
        this.templates = templates;
        this.documents = documents;
        this.properties = properties;
        this.json = json;
        this.conversion = conversion;
    }

    List<String> fields(String templateId) throws IOException {
        Path source = snapshot(templateId);
        try (WordMergePackage document = new WordMergePackage(source)) {
            return document.fields();
        } finally {
            Files.deleteIfExists(source);
        }
    }

    List<Result> generate(String templateId, JsonNode request) throws IOException {
        requirePublishPermit();
        try {
            return render(templateId, request);
        } finally {
            publish.release();
        }
    }

    /** 直接交付同一批渲染结果，PDF 使用经过校验的 DOCX 暂存件转换。@author WangYunL */
    void writeArchive(String templateId, JsonNode request, Path target, boolean pdf) throws IOException {
        requirePublishPermit();
        Path source = null;
        Path staged = null;
        try {
            source = snapshot(templateId);
            staged = Files.createFile(source.resolveSibling(snapshotKey() + ".snapshot"));
            try (WordMergePackage document = new WordMergePackage(source);
                 ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(target))) {
                TemplateMergeRequest batch = TemplateMergeRequest.parse(request, document.fields());
                long bytes = 0;
                long pdfBytes = 0;
                StringBuilder manifest = new StringBuilder("\uFEFF").append(batch.sourceRowLabel()).append(",生成文件\r\n");
                for (TemplateMergeRequest.RowData row : batch.rows()) {
                    bytes += stageDocument(document, staged, row);
                    if (bytes > MAX_BATCH_BYTES) {
                        throw tooLarge();
                    }
                    String name = outputName(row.name, pdf);
                    zip.putNextEntry(new ZipEntry(name));
                    if (pdf) {
                        pdfBytes += writePdf(staged, row, zip, MAX_BATCH_BYTES - pdfBytes);
                    } else {
                        Files.copy(staged, zip);
                    }
                    zip.closeEntry();
                    manifest.append(row.row).append(',').append(csvName(name)).append("\r\n");
                }
                zip.putNextEntry(new ZipEntry("生成清单.csv"));
                zip.write(manifest.toString().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        } finally {
            deleteSnapshot(staged);
            deleteSnapshot(source);
            publish.release();
        }
    }

    /** 样稿使用相同模板快照和生成规则，可下载已排版的 PDF。@author WangYunL */
    void writeSample(String templateId, JsonNode request, Path target, boolean pdf) throws IOException {
        requirePublishPermit();
        Path source = null;
        Path staged = null;
        try {
            source = snapshot(templateId);
            try (WordMergePackage document = new WordMergePackage(source)) {
                TemplateMergeRequest batch = TemplateMergeRequest.parse(request, document.fields());
                if (batch.rows().size() != 1) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "试生成只能选择一条记录");
                }
                TemplateMergeRequest.RowData row = batch.rows().get(0);
                staged = pdf ? Files.createFile(source.resolveSibling(snapshotKey() + ".snapshot")) : null;
                if (stageDocument(document, pdf ? staged : target, row) > MAX_BATCH_BYTES) {
                    throw tooLarge();
                }
                if (pdf) {
                    try (OutputStream output = Files.newOutputStream(target)) {
                        writePdf(staged, row, output, MAX_BATCH_BYTES);
                    }
                }
            }
        } finally {
            deleteSnapshot(staged);
            deleteSnapshot(source);
            publish.release();
        }
    }

    /** 转换结果逐个写出并释放，失败时带出原数据行供定位。@author WangYunL */
    private long writePdf(Path docx, TemplateMergeRequest.RowData row, OutputStream output, long remaining) throws IOException {
        try (InputStream input = Files.newInputStream(docx);
             ConversionService.Result result = conversion.previewDocxToPdf(row.name, input, null)) {
            long size = result.size();
            if (size > remaining) {
                throw tooLarge();
            }
            result.copyTo(output);
            return size;
        } catch (ResponseStatusException failure) {
            throw new ResponseStatusException(failure.getStatus(),
                "第 " + row.row + " 行的 PDF 未生成：" + failure.getReason(), failure);
        }
    }

    private static String outputName(String original, boolean pdf) {
        return pdf ? original.substring(0, original.lastIndexOf('.')) + ".pdf" : original;
    }

    private void requirePublishPermit() {
        if (!publish.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "另一批文档正在生成，请稍后重试");
        }
    }

    private static String csvName(String name) {
        String value = name;
        if (!value.isEmpty() && CSV_FORMULA_PREFIXES.indexOf(value.charAt(0)) >= 0) {
            value = "'" + value;
        }
        return '"' + value.replace("\"", "\"\"") + '"';
    }

    private List<Result> render(String templateId, JsonNode request) throws IOException {
        Path source = snapshot(templateId);
        List<Output> staged = new ArrayList<>();
        try (WordMergePackage document = new WordMergePackage(source)) {
            TemplateMergeRequest batch = TemplateMergeRequest.parse(request, document.fields());
            long bytes = 0;
            for (TemplateMergeRequest.RowData row : batch.rows()) {
                String id = resultId(templateId, batch.operationId(), row);
                LocalDocumentStore.Document saved = documents.findConversionResult(id);
                Output output = new Output(id, row, saved);
                staged.add(output);
                if (saved != null) {
                    bytes += saved.getSize();
                } else {
                    output.temp = Files.createFile(source.resolveSibling(snapshotKey() + ".snapshot"));
                    bytes += stageDocument(document, output.temp, row);
                }
                if (bytes > MAX_BATCH_BYTES) {
                    throw tooLarge();
                }
            }
            return publish(staged);
        } finally {
            cleanup(source, staged);
        }
    }

    /** 发布和直接下载使用同一 Word 生成及格式校验。@author WangYunL */
    private long stageDocument(WordMergePackage document, Path target, TemplateMergeRequest.RowData row) throws IOException {
        document.write(target, row.values);
        documents.validateOfficeSource(target, DocumentFormat.DOCX);
        long size = Files.size(target);
        if (size > properties.maxFileSizeBytes()) {
            throw tooLarge();
        }
        return size;
    }

    /** 全部暂存产物通过校验才开始发布。中途中断时可重试同一批。@author WangYunL */
    private List<Result> publish(List<Output> staged) throws IOException {
        List<Result> files = new ArrayList<>(staged.size());
        for (Output output : staged) {
            LocalDocumentStore.Document file = output.existing;
            if (file == null) {
                file = documents.publishConvertedCopy(output.temp, output.row.name, DocumentFormat.DOCX, output.id);
            }
            files.add(new Result(output.row.row, file));
        }
        return files;
    }

    private void cleanup(Path source, List<Output> staged) {
        // 单个文件暂时被占用时，继续清理其他文件，残余快照由启动清理。@author WangYunL
        for (Output output : staged) {
            deleteSnapshot(output.temp);
        }
        deleteSnapshot(source);
    }

    private void deleteSnapshot(Path path) {
        try {
            if (path != null) {
                Files.deleteIfExists(path);
            }
        } catch (IOException ignored) {
            // 工作台启动会清理本批使用的规范临时文件名。@author WangYunL
        }
    }

    private Path snapshot(String templateId) throws IOException {
        return templates.mergeSnapshot(templateId, SessionIdentity.username(), snapshotKey(), MAX_TEMPLATE_BYTES).content();
    }

    private static String snapshotKey() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private String resultId(String template, String operation, TemplateMergeRequest.RowData row) throws IOException {
        String identity = json.writeValueAsString(Arrays.asList("word-merge", SessionIdentity.username(), template,
            operation, row.row, row.name, row.values));
        return UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8)).toString();
    }

    private static ResponseStatusException tooLarge() {
        return new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "批量结果超过文件大小上限，请减少所选行");
    }

    /** 即将发布的文件，已成功的相同操作可直接取回。@author WangYunL */
    private static final class Output {
        final String id;
        final TemplateMergeRequest.RowData row;
        final LocalDocumentStore.Document existing;
        Path temp;

        Output(String id, TemplateMergeRequest.RowData row, LocalDocumentStore.Document existing) {
            this.id = id;
            this.row = row;
            this.existing = existing;
        }
    }

    /** 批量结果可从 Excel 行追溯到独立的文档库文件。@author WangYunL */
    static final class Result {
        public final int row;
        public final LocalDocumentStore.Document file;

        Result(int row, LocalDocumentStore.Document file) {
            this.row = row;
            this.file = file;
        }
    }
}
