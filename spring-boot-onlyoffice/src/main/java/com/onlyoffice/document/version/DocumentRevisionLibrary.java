package com.onlyoffice.document.version;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.onlyoffice.document.storage.BlankOfficeFiles;
import com.onlyoffice.document.storage.DocumentDigest;
import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.editor.DocumentVersionStore;
import com.onlyoffice.report.ReportDocumentAccess;
import com.onlyoffice.security.SessionIdentity;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** 组合保存记录和可校验的历史内容，历史操作受普通文件库权限约束。@author WangYunL */
@Service
public class DocumentRevisionLibrary {
    private static final String UPDATE_TIME = "updateTime";
    private static final String CONTENT_HASH = "contentHash";
    private static final String CONTENT = "content";
    private final LocalDocumentStore store;
    private final DocumentVersionStore versions;
    private final DocumentRevisionArchive archive;
    private final DocumentCheckpointMetadata checkpoints;
    private final ReportDocumentAccess reportAccess;
    private final Object archiveRestoreLock = new Object();

    DocumentRevisionLibrary(LocalDocumentStore store, DocumentVersionStore versions, DocumentRevisionArchive archive,
                            ReportDocumentAccess reportAccess, DocumentCheckpointMetadata checkpoints) {
        this.store = store;
        this.versions = versions;
        this.archive = archive;
        this.reportAccess = reportAccess;
        this.checkpoints = checkpoints;
    }

    /** 有摘要的旧记录只有匹配现存字节时才提供历史操作。@author WangYunL */
    public List<ObjectNode> history(String id) throws IOException {
        LocalDocumentStore.Document document = readable(id);
        List<ObjectNode> entries = versions.history(document.familyId());
        Set<String> managed = reportAccess.managedDocumentIds();
        if (!eligible(document, managed)) {
            return entries;
        }
        appendUploadedVersions(document, entries, managed);
        Map<String, LocalDocumentStore.Document> sources = new HashMap<>(entries.size() + 1);
        Map<String, String> currentDigests = new HashMap<>(entries.size() + 1);
        Set<String> shown = new HashSet<>();
        sources.put(id, document);
        for (ObjectNode record : entries) {
            record.put("verifiedHistory", true);
            // 历史列表的下载地址必须对应内容摘要，当前文件下载仍由原接口提供。@author WangYunL
            record.remove("newUrl");
            String sourceId = record.path("newFileId").asText();
            String digest = record.path(CONTENT_HASH).asText();
            if (!"SAVED".equals(record.path("status").asText()) || !DocumentRevisionArchive.validDigest(digest)) {
                continue;
            }
            if (!sources.containsKey(sourceId)) {
                sources.put(sourceId, historicalSource(sourceId, document, managed));
            }
            LocalDocumentStore.Document source = sources.get(sourceId);
            if (source != null && available(source, digest, currentDigests)) {
                setContent(record, sourceId, digest);
                if (id.equals(sourceId)) {
                    shown.add(digest);
                }
            }
        }
        appendCheckpoints(entries, document, shown);
        markCurrentContent(entries, document, currentDigests.get(id));
        appendCheckpointLabels(entries);
        entries.sort(Comparator.comparing((ObjectNode entry) -> Instant.parse(entry.path(UPDATE_TIME).asText())).reversed());
        return entries;
    }

    /** 同一份快照在多个保存事件中出现时共享标记，保留每条原始事件。@author WangYunL */
    private void appendCheckpointLabels(List<ObjectNode> entries) throws IOException {
        Map<String, DocumentCheckpointMetadata.Entry> labels = new HashMap<>(entries.size());
        for (ObjectNode entry : entries) {
            if (!entry.has(CONTENT)) {
                continue;
            }
            String source = entry.path(CONTENT).path("fileId").asText();
            String digest = entry.path(CONTENT).path("digest").asText();
            String key = source + '/' + digest;
            if (!labels.containsKey(key)) {
                labels.put(key, checkpoints.read(source, digest));
            }
            DocumentCheckpointMetadata.Entry label = labels.get(key);
            if (label != null) {
                label.addTo(entry);
            }
        }
    }

    /** 本地上传记录已在版本目录原子发布，合并同一版本族中的上传件及其当时的原稿。@author WangYunL */
    private void appendUploadedVersions(LocalDocumentStore.Document root, List<ObjectNode> entries, Set<String> managed) throws IOException {
        List<LocalDocumentStore.Document> uploads = store.list().stream()
            .filter(file -> file.uploaded() != null && root.familyId().equals(file.familyId()) && eligible(file, managed))
            .collect(Collectors.toList());
        for (LocalDocumentStore.Document document : uploads) {
            entries.add(document.uploaded().uploaded(document.getId()));
        }
        Set<String> known = new HashSet<>(entries.size() + 1);
        for (ObjectNode entry : entries) {
            if ("SAVED".equals(entry.path("status").asText())) {
                known.add(entry.path("newFileId").asText() + '/' + entry.path(CONTENT_HASH).asText());
            }
        }
        for (LocalDocumentStore.Document document : uploads) {
            UploadedDocumentVersion uploaded = document.uploaded();
            if (known.add(uploaded.sourceId + '/' + uploaded.sourceDigest)) {
                entries.add(uploaded.baseline());
            }
        }
    }

    /** 标记与现稿内容相同的记录，便于选择一个有变化的版本作为原稿。@author WangYunL */
    private void markCurrentContent(List<ObjectNode> entries, LocalDocumentStore.Document document, String cachedDigest)
        throws IOException {
        if (!document.isEditable() || entries.stream().noneMatch(entry -> entry.has(CONTENT))) {
            return;
        }
        String digest = cachedDigest == null ? DocumentDigest.sha256(document.content()) : cachedDigest;
        for (ObjectNode entry : entries) {
            if (digest.equals(entry.path(CONTENT).path("digest").asText())) {
                entry.put("currentContent", true);
            }
        }
    }

    /** 查看、下载、复制和比较通过同一入口重新验证文件权限与摘要。@author WangYunL */
    public LocalDocumentStore.Document source(String fileId, String digest) throws IOException {
        if (!DocumentRevisionArchive.validDigest(digest)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "历史版本标识无效");
        }
        LocalDocumentStore.Document document;
        Path path;
        synchronized (reportAccess.writeLock()) {
            document = readable(fileId);
            if (!document.isEditable() || document.isInternal() || reportAccess.isManagedDocument(fileId)) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "该文件没有普通文件库的历史副本");
            }
            path = archive.archived(document, digest);
            if (path == null && digest.equals(DocumentDigest.sha256(document.content()))) {
                path = archive.retain(document, digest);
            }
        }
        if (path == null || !digest.equals(DocumentDigest.sha256(path))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "这条记录的原始版本内容当前不可用");
        }
        return store.archivedRevision(document, digest, path);
    }

    /** 原生时间线使用普通可编辑 Office 文件的归档，绑定报告的文件仍走报告流程。@author WangYunL */
    public boolean timelineAvailable(LocalDocumentStore.Document document) throws IOException {
        if (document.getId() == null || !document.isEditable()) {
            return false;
        }
        LocalDocumentStore.Document current = readable(document.getId());
        return !current.isInternal() && !reportAccess.isManagedDocument(current.getId());
    }

    /** 限定在当前查看会话的文档谱系内，再用通用入口验证历史内容的摘要。@author WangYunL */
    public LocalDocumentStore.Document timelineSource(LocalDocumentStore.Document root, String fileId, String digest)
        throws IOException {
        LocalDocumentStore.Document candidate = readable(fileId);
        if (!root.familyId().equals(candidate.familyId()) || candidate.format() != root.format()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "该版本不属于当前文档");
        }
        return source(fileId, digest);
    }

    LocalDocumentStore.Document copy(String fileId, String digest, String name) throws IOException {
        LocalDocumentStore.Document source = source(fileId, digest);
        String fileName = BlankOfficeFiles.fileName(name, source.format());
        try (InputStream input = Files.newInputStream(source.content())) {
            return store.publishIndependentCopy(fileName, input, source.getSize());
        }
    }

    /** 留档包内容与清单校验后，再校验 Office 包结构并发布独立文件。@author WangYunL */
    public LocalDocumentStore.Document restoreArchivedCopy(String name, String entry, InputStream input, long expectedSize,
                                                           String digest, String operationId) throws IOException {
        DocumentFormat format = DocumentFormat.fromName(entry);
        String fileName = BlankOfficeFiles.fileName(name, format);
        String resultId = archiveRestoreId(operationId, digest, entry, fileName);
        if (resultId != null) {
            LocalDocumentStore.Document existing = store.findConversionResult(resultId);
            if (existing != null) {
                return existing;
            }
        }
        Path staged = Files.createTempFile("office-history-restore-", ".ooxml");
        try {
            Files.copy(input, staged, StandardCopyOption.REPLACE_EXISTING);
            store.validateOfficeSource(staged, format);
            try (InputStream copy = Files.newInputStream(staged)) {
                if (resultId == null) {
                    return store.publishIndependentCopy(fileName, copy, expectedSize);
                }
                // 结果文件原子发布；同一操作的并发重试复用其文件标识。@author WangYunL
                synchronized (archiveRestoreLock) {
                    return store.publishIndependentCopy(fileName, copy, expectedSize, resultId);
                }
            }
        } finally {
            Files.deleteIfExists(staged);
        }
    }

    private static String archiveRestoreId(String operationId, String digest, String entry, String fileName) {
        if (operationId.isEmpty()) {
            return null;
        }
        if (!LocalDocumentStore.validId(operationId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "恢复操作标识无效");
        }
        String scope = "archive-restore\n" + operationId + '\n' + digest + '\n' + DocumentDigest.sha256(entry) + '\n'
            + DocumentDigest.sha256(fileName) + '\n' + SessionIdentity.username();
        return UUID.nameUUIDFromBytes(DocumentDigest.sha256(scope).getBytes(StandardCharsets.US_ASCII)).toString();
    }

    /** 两侧先完成 Office 结构校验，再按固定顺序发布可重试的独立对比副本。@author WangYunL */
    public ArchivedPair restoreArchivedPair(ArchiveDraft original, ArchiveDraft revised, String operationId) throws IOException {
        if (!LocalDocumentStore.validId(operationId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "恢复操作标识无效");
        }
        DocumentFormat format = DocumentFormat.fromName(original.entry);
        if (!format.editable() || format != DocumentFormat.fromName(revised.entry)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择同一 Office 格式的两份稿件");
        }
        try (PreparedArchive left = prepareArchive(original, format, operationId);
             PreparedArchive right = prepareArchive(revised, format, operationId)) {
            synchronized (archiveRestoreLock) {
                return new ArchivedPair(publishArchive(left), publishArchive(right), original.digest, revised.digest);
            }
        }
    }

    private PreparedArchive prepareArchive(ArchiveDraft draft, DocumentFormat format, String operationId) throws IOException {
        int extension = draft.entry.lastIndexOf('.');
        String name = BlankOfficeFiles.fileName(draft.entry.substring(0, extension) + "-留档副本", format);
        String id = archiveRestoreId(operationId, draft.digest, draft.entry, name);
        Path staged = Files.createTempFile("office-history-restore-", ".ooxml");
        boolean ready = false;
        try {
            Files.copy(draft.input, staged, StandardCopyOption.REPLACE_EXISTING);
            store.validateOfficeSource(staged, format);
            ready = true;
            return new PreparedArchive(staged, name, id, draft.bytes);
        } finally {
            if (!ready) {
                Files.deleteIfExists(staged);
            }
        }
    }

    private LocalDocumentStore.Document publishArchive(PreparedArchive prepared) throws IOException {
        try (InputStream content = Files.newInputStream(prepared.path)) {
            return store.publishIndependentCopy(prepared.name, content, prepared.bytes, prepared.id);
        }
    }

    /** 已校验的留档包输入。@author WangYunL */
    public static final class ArchiveDraft {
        private final InputStream input;
        private final String entry;
        private final long bytes;
        private final String digest;

        public ArchiveDraft(InputStream input, String entry, long bytes, String digest) {
            this.input = input;
            this.entry = entry;
            this.bytes = bytes;
            this.digest = digest;
        }
    }

    /** 将两个新文件及来自留档包的内容摘要绑定到比较入口。@author WangYunL */
    public static final class ArchivedPair {
        public final LocalDocumentStore.Document original;
        public final LocalDocumentStore.Document revised;
        public final String originalDigest;
        public final String revisedDigest;

        private ArchivedPair(LocalDocumentStore.Document original, LocalDocumentStore.Document revised,
                             String originalDigest, String revisedDigest) {
            this.original = original;
            this.revised = revised;
            this.originalDigest = originalDigest;
            this.revisedDigest = revisedDigest;
        }
    }

    /** 分别管理两侧暂存文件，任一侧验证失败都先释放两侧资源。@author WangYunL */
    private static final class PreparedArchive implements AutoCloseable {
        private final Path path;
        private final String name;
        private final String id;
        private final long bytes;

        private PreparedArchive(Path path, String name, String id, long bytes) {
            this.path = path;
            this.name = name;
            this.id = id;
            this.bytes = bytes;
        }

        @Override
        public void close() throws IOException {
            Files.deleteIfExists(path);
        }
    }

    private LocalDocumentStore.Document readable(String id) throws IOException {
        LocalDocumentStore.Document document = store.require(id);
        SessionIdentity.requireRead(reportAccess, id, document.isInternal());
        return document;
    }

    private LocalDocumentStore.Document historicalSource(String id, LocalDocumentStore.Document root, Set<String> managed)
        throws IOException {
        try {
            LocalDocumentStore.Document source = store.require(id);
            return root.familyId().equals(source.familyId()) && eligible(source, managed) ? source : null;
        } catch (ResponseStatusException unavailable) {
            if (unavailable.getStatus() == HttpStatus.NOT_FOUND) {
                return null;
            }
            throw unavailable;
        }
    }

    private boolean available(LocalDocumentStore.Document source, String digest, Map<String, String> currentDigests)
        throws IOException {
        if (archive.archived(source, digest) != null) {
            return true;
        }
        if (!currentDigests.containsKey(source.getId())) {
            currentDigests.put(source.getId(), DocumentDigest.sha256(source.content()));
        }
        return digest.equals(currentDigests.get(source.getId()));
    }

    private void appendCheckpoints(List<ObjectNode> entries, LocalDocumentStore.Document document, Set<String> shown)
        throws IOException {
        for (Path path : archive.list(document)) {
            String digest = path.getFileName().toString();
            if (shown.add(digest)) {
                ObjectNode item = JsonNodeFactory.instance.objectNode().put("key", "checkpoint-" + digest)
                    .put("saveMode", "checkpoint").put("status", "SAVED").put("verifiedHistory", true)
                    .put(UPDATE_TIME, Files.getLastModifiedTime(path).toInstant().toString())
                    .put("fileSize", Files.size(path));
                setContent(item, document.getId(), digest);
                entries.add(item);
            }
        }
    }

    private static void setContent(ObjectNode row, String fileId, String digest) {
        row.putObject(CONTENT).put("fileId", fileId).put("digest", digest);
        row.put("newUrl", "/api/documents/" + fileId + "/versions/" + digest + "/download");
    }

    private static boolean eligible(LocalDocumentStore.Document document, Set<String> managed) {
        return document.isEditable() && !document.isInternal() && !managed.contains(document.getId());
    }
}
