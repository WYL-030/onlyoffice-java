package com.onlyoffice.document.storage;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.onlyoffice.config.OnlyOfficeProperties;
import com.onlyoffice.document.search.EpubPackageValidation;
import com.onlyoffice.document.version.DocumentRevisionArchive;
import com.onlyoffice.document.version.UploadedDocumentVersion;
import com.onlyoffice.integration.external.ExternalDocumentSource;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.zip.ZipFile;
import javax.annotation.PreDestroy;

/** 上传、枚举和原子写回本地文件，保持文档 ID 和原始文件名。@author WangYunL */
@Repository
public class LocalDocumentStore {
    public static final int MAX_FILENAME_LENGTH = 200;
    private static final int COPY_BUFFER_SIZE = 16384;
    private static final int ZIP_LOCAL_HEADER = 0x504b0304;
    private static final int ZIP_END_HEADER = 0x504b0506;
    private static final int ZIP_SPANNED_HEADER = 0x504b0708;
    private static final String OFFICE_CONTENT_TYPES = "[Content_Types].xml";
    private static final String OPEN_DOCUMENT_CONTENT = "content.xml";
    private static final byte[] PDF_HEADER = "%PDF-".getBytes(StandardCharsets.US_ASCII);
    private final OnlyOfficeProperties properties;
    private final ObjectMapper json;
    private final DocumentRevisionArchive revisionArchive;
    private final Path documents;
    private final Path snapshots;
    private final FileChannel lockChannel;
    private final FileLock storageLock;

    LocalDocumentStore(OnlyOfficeProperties properties, ObjectMapper json, DocumentRevisionArchive revisionArchive) throws IOException {
        this.properties = properties;
        this.json = json;
        this.revisionArchive = revisionArchive;
        Path root = Files.createDirectories(properties.getStorageDirectory().toAbsolutePath().normalize());
        this.documents = Files.createDirectories(root.resolve("documents"));
        this.snapshots = Files.createDirectories(root.resolve("snapshots"));
        this.lockChannel = FileChannel.open(root.resolve("application.lock"), StandardOpenOption.CREATE,
            StandardOpenOption.WRITE);
        try {
            this.storageLock = lockChannel.tryLock();
            if (storageLock == null) {
                throw new IOException("文档存储目录已被另一个应用进程使用");
            }
            clearPreviousSnapshots();
        } catch (RuntimeException | IOException e) {
            lockChannel.close();
            throw e;
        }
    }

    /** 元数据及内容同目录暂存，写齐后发布，避免中途失败产生半个文档。@author WangYunL */
    public Document upload(String originalName, InputStream input) throws IOException {
        return publish(originalName, input, UUID.randomUUID().toString(), null, -1, false);
    }

    /** 从模板或历史源发布独立文件，发布前校验流长度。@author WangYunL */
    public Document publishIndependentCopy(String name, InputStream input, long expectedSize) throws IOException {
        return publish(name, input, UUID.randomUUID().toString(), null, expectedSize, false);
    }

    /** 明确指定副本标识，响应丢失后用同一标识取回已发布结果。@author WangYunL */
    public Document publishIndependentCopy(String name, InputStream input, long expectedSize, String resultId) throws IOException {
        return publish(name, input, resultId, null, expectedSize, false);
    }

    public Document uploadInternal(String originalName, InputStream input) throws IOException {
        return publish(originalName, input, UUID.randomUUID().toString(), null, -1, true);
    }

    /** 使用编辑周期确定的文件 ID 发布新版本，重试不会重复生成文件。@author WangYunL */
    public Document publishVersion(Document source, InputStream input, String id, long expectedSize) throws IOException {
        // 编辑会话可能早于改名，本地后继版本沿用提交时的名称。@author WangYunL
        Document current = source.getId() == null ? source : require(source.getId());
        return publish(current.getName(), input, id, source.familyId(), expectedSize, source.isInternal());
    }

    /** 仅原子替换名称元数据，并保留历史文件可能含有的其他字段。@author WangYunL */
    Document rename(Document current, String name) throws IOException {
        updateMetadata(current, values -> values.put("name", name));
        return require(current.getId());
    }

    /** 和改名一样替换完整元数据，正文、归档与旧名字保持原文件关联。@author WangYunL */
    void setTrash(Document current, DocumentTrashState state) throws IOException {
        updateMetadata(current, state::write);
    }

    /** 原子更新编辑锁元数据，正文和历史归档继续按原标识读取。@author WangYunL */
    Document setEditLock(Document current, DocumentEditLock lock) throws IOException {
        updateMetadata(current, lock::write);
        return require(current.getId());
    }

    /** 共享说明按文件读取和保存，不与正文或在线历史一起改写。@author WangYunL */
    DocumentDescription readDescription(Document current) throws IOException {
        return DocumentDescription.read(readMetadata(current.content().resolveSibling("metadata.json")));
    }

    void setDescription(Document current, DocumentDescription description) throws IOException {
        updateMetadata(current, description::write);
    }

    private void updateMetadata(Document current, Consumer<ObjectNode> update) throws IOException {
        Path metadata = current.content().resolveSibling("metadata.json");
        ObjectNode values = readMetadata(metadata);
        update.accept(values);
        Path staged = Files.createTempFile(metadata.getParent(), ".metadata-", ".tmp");
        try {
            json.writeValue(staged.toFile(), values);
            Files.move(staged, metadata, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(staged);
        }
    }

    private ObjectNode readMetadata(Path metadata) throws IOException {
        try (InputStream input = Files.newInputStream(metadata)) {
            return (ObjectNode) json.readTree(input);
        }
    }

    /** 检查转换包的主部件后按普通文件发布，不写入源文件的版本链。@author WangYunL */
    public Document publishConvertedCopy(Path path, String name, DocumentFormat format) throws IOException {
        return publishConvertedCopy(path, name, format, UUID.randomUUID().toString());
    }

    /** 检查产物格式并按指定的操作标识发布独立副本。@author WangYunL */
    public Document publishConvertedCopy(Path path, String name, DocumentFormat format, String resultId) throws IOException {
        validateConvertedFile(path, format);
        try (InputStream input = Files.newInputStream(path)) {
            return publish(name, input, resultId, null, Files.size(path), false);
        }
    }

    /** 重试时读取同一操作已发布的结果，普通文件路径仍由合法 UUID 限制。@author WangYunL */
    public Document findConversionResult(String id) throws IOException {
        if (!containsStored(id)) {
            return null;
        }
        return require(id);
    }

    /** 回收中文件仍属于已发布文档，清理目录预留时不能把它当作缺失。@author WangYunL */
    public boolean containsStored(String id) {
        return validId(id) && Files.isDirectory(documents.resolve(id), LinkOption.NOFOLLOW_LINKS);
    }

    /** 扩展名变长时保留合法的完整文件名，避免截断 UTF-16 代理项。@author WangYunL */
    public String conversionName(String stem, DocumentFormat format) {
        String suffix = "." + format.extension();
        int end = Math.min(stem.length(), MAX_FILENAME_LENGTH - suffix.length());
        if (end > 0 && Character.isHighSurrogate(stem.charAt(end - 1))) {
            end--;
        }
        return stem.substring(0, end) + suffix;
    }

    /** 对现代 Office 源文件核验实际格式，避免被转换器猜为纯文本。@author WangYunL */
    public void validateOfficeSource(Path path, DocumentFormat format) {
        try {
            validateConvertedFile(path, format);
        } catch (IOException failure) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "源文件内容与 Office 扩展名不符", failure);
        }
    }

    /** 转换下载和持久化发布共用目标格式校验。@author WangYunL */
    public void validateConvertedFile(Path path, DocumentFormat format) throws IOException {
        if (format == DocumentFormat.PDF) {
            try (InputStream input = Files.newInputStream(path)) {
                for (byte expected : PDF_HEADER) {
                    if (input.read() != expected) {
                        throw new IOException("转换产物与 PDF 格式不符");
                    }
                }
            }
            return;
        }
        if (format == DocumentFormat.ODT || format == DocumentFormat.ODS || format == DocumentFormat.ODP) {
            validateOpenDocument(path, format);
            return;
        }
        if (format == DocumentFormat.EPUB) {
            EpubPackageValidation.validate(path);
            return;
        }
        String part;
        switch (format) {
            case DOCX: part = "word/document.xml"; break;
            case XLSX: part = "xl/workbook.xml"; break;
            case PPTX: part = "ppt/presentation.xml"; break;
            default: throw new IllegalArgumentException("转换目标必须是可编辑的 Office 格式");
        }
        try (ZipFile zip = new ZipFile(path.toFile())) {
            if (zip.getEntry(OFFICE_CONTENT_TYPES) == null || zip.getEntry(part) == null) {
                throw new IOException("转换产物与请求格式不符");
            }
        }
    }

    private void validateOpenDocument(Path path, DocumentFormat format) throws IOException {
        try (ZipFile zip = new ZipFile(path.toFile())) {
            java.util.zip.ZipEntry mime = zip.getEntry("mimetype");
            if (mime == null || zip.getEntry(OPEN_DOCUMENT_CONTENT) == null) {
                throw new IOException("转换产物缺少开放文档部件");
            }
            try (InputStream input = zip.getInputStream(mime)) {
                for (byte expected : format.mediaType().getBytes(StandardCharsets.US_ASCII)) {
                    if (input.read() != expected) {
                        throw new IOException("转换产物与开放文档格式不符");
                    }
                }
                if (input.read() != -1) {
                    throw new IOException("转换产物的媒体类型无效");
                }
            }
        }
    }

    private Document publish(String originalName, InputStream input, String id, String familyId, long expectedSize,
                             boolean internal)
        throws IOException {
        return publish(originalName, input, id, familyId, expectedSize, internal, null);
    }

    /** 新版本及上传记录同一目录发布，成功后即可在版本链中发现。@author WangYunL */
    public Document publishUploadedVersion(Document source, InputStream input, String id, UploadedDocumentVersion uploaded) throws IOException {
        return publish(uploaded.name, input, id, source.familyId(), uploaded.size, false, uploaded);
    }

    private Document publish(String originalName, InputStream input, String id, String familyId, long expectedSize,
                             boolean internal, UploadedDocumentVersion uploaded) throws IOException {
        String name = fileName(originalName);
        DocumentFormat format = DocumentFormat.fromName(name);
        if (Files.isDirectory(documents.resolve(id), LinkOption.NOFOLLOW_LINKS)) {
            return require(id);
        }
        Path temp = Files.createTempDirectory(documents, ".upload-");
        try {
            long size = writeLimited(input, temp.resolve("content"));
            ensureSize(size, expectedSize);
            if (format == DocumentFormat.EPUB) {
                validateEpubUpload(temp.resolve("content"));
            }
            if (familyId != null) {
                validateCallbackFormat(format, temp.resolve("content"));
            }
            ObjectNode metadata = json.createObjectNode().put("name", name)
                .put("familyId", familyId == null ? id : familyId).put("internal", internal);
            if (uploaded != null) {
                uploaded.write(metadata);
            }
            json.writeValue(temp.resolve("metadata.json").toFile(), metadata);
            Files.move(temp, documents.resolve(id), StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temp.resolve("metadata.json"));
            Files.deleteIfExists(temp.resolve("content"));
            Files.deleteIfExists(temp);
        }
        return describe(id, familyId == null ? id : familyId, name, format, documents.resolve(id).resolve("content"),
            internal, DocumentTrashState.ACTIVE, uploaded);
    }

    public List<Document> list() throws IOException {
        return list(false);
    }

    /** 无效电子书在发布前拒绝，临时内容由原有上传流程清理。@author WangYunL */
    private static void validateEpubUpload(Path path) {
        try {
            EpubPackageValidation.validate(path);
        } catch (IOException failure) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "EPUB 内容无效或超出处理范围", failure);
        }
    }

    /** 回收站与文件库使用独立可见集合，所有普通取件路径继续走 require。@author WangYunL */
    public List<Document> trashed() throws IOException {
        return list(true);
    }

    private List<Document> list(boolean trash) throws IOException {
        List<Document> result = new ArrayList<>();
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(documents)) {
            for (Path entry : entries) {
                String id = entry.getFileName().toString();
                if (validId(id) && Files.isDirectory(entry, LinkOption.NOFOLLOW_LINKS)) {
                    Document stored = read(id, entry);
                    if (stored.trash().inTrash() == trash) {
                        result.add(stored);
                    }
                }
            }
        }
        result.sort(Comparator.comparing(Document::getUpdatedAt).reversed().thenComparing(Document::getId));
        return result;
    }

    /** 回收中的文件对既有列表、编辑、下载和转换调用表现为不可用。@author WangYunL */
    public Document require(String id) throws IOException {
        Document document = requireStored(id);
        if (document.trash().inTrash()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "文档不存在");
        }
        return document;
    }

    public Document requireStored(String id) throws IOException {
        Path dir = validId(id) ? documents.resolve(id) : null;
        if (dir == null || !Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "文档不存在");
        }
        return read(id, dir);
    }

    private Document read(String id, Path dir) throws IOException {
        try (InputStream input = Files.newInputStream(dir.resolve("metadata.json"))) {
            JsonNode metadata = json.readTree(input);
            String name = metadata.path("name").asText();
            return describe(id, metadata.path("familyId").asText(id), name, DocumentFormat.fromName(name),
                dir.resolve("content"), metadata.path("internal").asBoolean(false), DocumentTrashState.read(metadata),
                UploadedDocumentVersion.read(metadata), DocumentEditLock.read(metadata));
        }
    }

    /** 会话期间保留首次打开的文件字节，强制保存不会修改已发出的下载地址。@author WangYunL */
    public Path snapshot(Document document, String key) throws IOException {
        return snapshot(document.content(), key);
    }

    /** 对已经完成版本核验的临时快照建立独立会话文件。@author WangYunL */
    public Path snapshot(Path prepared, String key) throws IOException {
        Path target = snapshots.resolve(key + ".snapshot");
        try {
            return Files.createLink(target, prepared);
        } catch (UnsupportedOperationException | IOException e) {
            return Files.copy(prepared, target);
        }
    }

    /** 整目录归档可只含空目录，直接在现有快照目录建立临时归档。@author WangYunL */
    public Path newFolderArchive() throws IOException {
        return Files.createTempFile(snapshots, "folder-", ".snapshot");
    }

    /** 外部文档只在编辑周期内保留源快照，成功写回时才发布到本地文档库。@author WangYunL */
    public Document externalSnapshot(ExternalDocumentSource.Source source, String key, InputStream input) throws IOException {
        return temporaryDocument(source.getResourceKey(), source.getName(), source.getFormat(), key, input, -1);
    }

    /** 模板预览与外部文档共用临时目录和流大小校验。@author WangYunL */
    public Document temporaryDocument(String resourceKey, String name, DocumentFormat format, String key,
                               InputStream input, long expectedSize) throws IOException {
        Path path = snapshots.resolve(key + ".snapshot");
        try {
            ensureSize(writeLimited(input, path), expectedSize);
            return describe(null, resourceKey, name, format, path, false);
        } catch (IOException | RuntimeException e) {
            Files.deleteIfExists(path);
            throw e;
        }
    }

    /** 文件流先落到同目录临时文件，再原子替换当前版本。@author WangYunL */
    public void replace(Document document, InputStream input, long expectedSize, boolean keepRevision) throws IOException {
        Path temp = Files.createTempFile(document.content().getParent(), ".saving-", ".tmp");
        try {
            long size = writeLimited(input, temp);
            ensureSize(size, expectedSize);
            validateCallbackFormat(document.format(), temp);
            if (keepRevision) {
                revisionArchive.beforeReplace(document, temp);
            }
            Files.move(temp, document.content(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /** 历史只读源用专属资源标识，避免被当作当前文件或进入编辑回调。@author WangYunL */
    public Document archivedRevision(Document source, String digest, Path path) throws IOException {
        return describe(null, "revision:" + source.getId() + ":" + digest, source.getName(), source.format(), path, false);
    }

    private long writeLimited(InputStream input, Path path) throws IOException {
        long total = 0;
        byte[] buffer = new byte[COPY_BUFFER_SIZE];
        try (OutputStream output = Files.newOutputStream(path)) {
            int size;
            while ((size = input.read(buffer)) != -1) {
                total += size;
                if (total > properties.maxFileSizeBytes()) {
                    throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "文件超过大小限制");
                }
                output.write(buffer, 0, size);
            }
        }
        if (total == 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "文件内容为空");
        }
        return total;
    }

    private void ensureSize(long actualSize, long expectedSize) throws IOException {
        if (expectedSize >= 0 && actualSize != expectedSize) {
            throw new IOException("回调文件下载不完整");
        }
    }

    /** 与原模块一致，回写仅接受具有 ZIP 文件头的可编辑 Office 格式。@author WangYunL */
    private void validateCallbackFormat(DocumentFormat format, Path file) throws IOException {
        if (!format.editable()) {
            throw new IllegalArgumentException("回调文档类型不允许写回");
        }
        try (DataInputStream input = new DataInputStream(Files.newInputStream(file))) {
            int signature = input.readInt();
            if (signature != ZIP_LOCAL_HEADER && signature != ZIP_END_HEADER && signature != ZIP_SPANNED_HEADER) {
                throw new IllegalArgumentException("回调文档内容与文件格式不符");
            }
        }
    }

    private Document describe(String id, String familyId, String name, DocumentFormat format, Path content, boolean internal)
        throws IOException {
        return describe(id, familyId, name, format, content, internal, DocumentTrashState.ACTIVE, null);
    }

    private Document describe(String id, String familyId, String name, DocumentFormat format, Path content, boolean internal,
                              DocumentTrashState trash, UploadedDocumentVersion uploaded) throws IOException {
        return describe(id, familyId, name, format, content, internal, trash, uploaded, DocumentEditLock.DEFAULT);
    }

    /** 只有已保存文件从元数据读取编辑锁，新副本和只读快照使用初始状态。@author WangYunL */
    private Document describe(String id, String familyId, String name, DocumentFormat format, Path content, boolean internal,
                              DocumentTrashState trash, UploadedDocumentVersion uploaded, DocumentEditLock editLock) throws IOException {
        BasicFileAttributes attributes = Files.readAttributes(content, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (!attributes.isRegularFile()) {
            throw new IOException("文档内容文件无效");
        }
        return new Document(id, familyId, name, format, attributes.size(), attributes.lastModifiedTime().toInstant(), content,
            internal, trash, uploaded, editLock);
    }

    /** 常规上传和目录内发布共用名称规则。@author WangYunL */
    public static String fileName(String originalName) {
        if (originalName == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "缺少文件名");
        }
        String relative = originalName.replace('\\', '/');
        String name = relative.substring(relative.lastIndexOf('/') + 1).trim();
        if (name.isEmpty() || name.length() > MAX_FILENAME_LENGTH || name.codePoints().anyMatch(Character::isISOControl)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "文件名为空、过长或包含控制字符");
        }
        return name;
    }

    /** 文件访问和副本请求使用相同的小写 UUID 格式。@author WangYunL */
    public static boolean validId(String value) {
        return value != null && value.matches("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}");
    }

    private void clearPreviousSnapshots() throws IOException {
        // 已获得本地存储独占锁，旧进程的临时会话下载文件可安全清理。@author WangYunL
        try (DirectoryStream<Path> paths = Files.newDirectoryStream(snapshots, "*.snapshot")) {
            for (Path path : paths) {
                if (path.getFileName().toString().matches("[0-9a-f]{32}\\.snapshot")
                    && Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                    Files.deleteIfExists(path);
                }
            }
        }
    }

    @PreDestroy
    void close() throws IOException {
        try {
            clearPreviousSnapshots();
        } finally {
            try {
                storageLock.release();
            } finally {
                lockChannel.close();
            }
        }
    }

    /** 返回给文件列表的元数据及服务端文件定位信息。@author WangYunL */
    public static final class Document {
        private final String id;
        private final String familyId;
        private final String name;
        private final DocumentFormat format;
        private final long size;
        private final Instant updatedAt;
        private final Path content;
        private final boolean internal;
        private final DocumentTrashState trash;
        private final UploadedDocumentVersion uploaded;
        private final DocumentEditLock editLock;

        Document(String id, String familyId, String name, DocumentFormat format, long size, Instant updatedAt,
                 Path content, boolean internal) {
            this(id, familyId, name, format, size, updatedAt, content, internal, DocumentTrashState.ACTIVE, null, DocumentEditLock.DEFAULT);
        }

        private Document(String id, String familyId, String name, DocumentFormat format, long size, Instant updatedAt,
                         Path content, boolean internal, DocumentTrashState trash, UploadedDocumentVersion uploaded, DocumentEditLock editLock) {
            this.id = id;
            this.familyId = familyId;
            this.name = name;
            this.format = format;
            this.size = size;
            this.updatedAt = updatedAt;
            this.content = content;
            this.internal = internal;
            this.trash = trash;
            this.uploaded = uploaded;
            this.editLock = editLock;
        }

        public String getId() { return id; }
        public String getName() { return name; }
        public String getFileType() { return format.extension(); }
        public long getSize() { return size; }
        public Instant getUpdatedAt() { return updatedAt; }
        public boolean isEditable() { return format.editable(); }
        public boolean isEditLocked() { return editLock.locked; }
        @JsonInclude(JsonInclude.Include.NON_EMPTY)
        public String getEditLockRevision() { return editLock.revision; }

        /** 在线编辑、保存回调与本地新版本发布使用同一项编辑保护。@author WangYunL */
        public void requireUnlocked() {
            if (isEditLocked()) {
                throw new ResponseStatusException(HttpStatus.LOCKED, "文件编辑已锁定，请解除锁定后再操作");
            }
        }
        @JsonInclude(JsonInclude.Include.NON_EMPTY)
        public String getTrashCycle() { return trash.cycle; }
        DocumentTrashState trash() { return trash; }
        public UploadedDocumentVersion uploaded() { return uploaded; }
        @com.fasterxml.jackson.annotation.JsonIgnore
        public boolean isInternal() { return internal; }
    public     String familyId() { return familyId; }
    public     DocumentFormat format() { return format; }
    public     Path content() { return content; }
    }
}
