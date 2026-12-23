package com.onlyoffice.document.batch;

import com.onlyoffice.document.storage.DocumentDigest;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Semaphore;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** 读取压缩包条目并校验实际字节，不解包到本地目录。@author WangYunL */
@Service
final class BatchChecksumVerifier {
    static final int MAX_DIRECTORIES = 1000;
    static final int MAX_MANIFEST = 512 * 1024;
    private static final long MAX_ARCHIVE = DocumentBatchArchive.MAX_BYTES + 4L * 1024 * 1024;
    private static final int BUFFER_SIZE = 16384;
    private static final int MAX_CONCURRENT = 2;
    private final Semaphore permits = new Semaphore(MAX_CONCURRENT);

    Verification verify(InputStream input, long contentLength) throws IOException {
        if (contentLength > MAX_ARCHIVE) {
            throw tooLarge();
        }
        if (!permits.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "ZIP 校验正忙，请稍后重试");
        }
        Path archive = null;
        try {
            archive = Files.createTempFile("office-checksum-verify-", ".zip");
            MessageDigest digest = DocumentDigest.digest();
            try (OutputStream output = new DigestOutputStream(Files.newOutputStream(archive), digest)) {
                copyLimited(input, output, MAX_ARCHIVE);
            }
            try (ZipFile zip = new ZipFile(archive.toFile(), StandardCharsets.UTF_8)) {
                return verify(zip, DocumentDigest.hex(digest.digest()));
            } catch (IOException | IllegalArgumentException failure) {
                throw BatchChecksumManifest.invalid("无法读取 ZIP 中的文件或校验清单");
            }
        } finally {
            permits.release();
            if (archive != null) {
                Files.deleteIfExists(archive);
            }
        }
    }

    private Verification verify(ZipFile zip, String archiveSha256) throws IOException {
        Map<String, ZipEntry> entries = entries(zip);
        ZipEntry manifest = entries.remove(DocumentBatchArchive.CHECKSUMS);
        if (manifest == null) {
            throw BatchChecksumManifest.invalid("ZIP 中没有 SHA256SUMS.txt 校验清单");
        }
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (InputStream input = zip.getInputStream(manifest)) {
            copyLimited(input, buffer, MAX_MANIFEST);
        }
        Map<String, String> expected = BatchChecksumManifest.parse(buffer.toByteArray());
        List<Item> items = new ArrayList<>(expected.size());
        long remaining = DocumentBatchArchive.MAX_BYTES;
        for (Map.Entry<String, String> row : expected.entrySet()) {
            ZipEntry source = entries.remove(row.getKey());
            if (source == null) {
                items.add(new Item(row.getKey(), Status.MISSING, row.getValue(), null));
                continue;
            }
            DocumentDigest.Measurement actual;
            try (InputStream input = zip.getInputStream(source)) {
                actual = DocumentDigest.measure(input, remaining);
            }
            remaining -= actual.bytes;
            Status status = row.getValue().equals(actual.sha256) ? Status.MATCHED : Status.MISMATCH;
            items.add(new Item(row.getKey(), status, row.getValue(), actual.sha256));
        }
        for (String unlisted : entries.keySet()) {
            items.add(new Item(unlisted, Status.UNLISTED, null, null));
        }
        return new Verification(items, archiveSha256);
    }

    private Map<String, ZipEntry> entries(ZipFile zip) {
        if (zip.size() < 1 || zip.size() > MAX_DIRECTORIES + LibraryFolderArchive.MAX_FILES + 1) {
            throw BatchChecksumManifest.invalid("ZIP 条目数量超出校验上限");
        }
        Set<String> names = new HashSet<>();
        Map<String, ZipEntry> entries = new LinkedHashMap<>();
        long total = 0;
        int directoryCount = 0;
        Enumeration<? extends ZipEntry> candidates = zip.entries();
        while (candidates.hasMoreElements()) {
            ZipEntry entry = candidates.nextElement();
            String name = entry.getName();
            boolean directory = entry.isDirectory();
            String path = directory ? name.substring(0, name.length() - 1) : name;
            if (!BatchChecksumManifest.validPath(path) || !names.add(path.toLowerCase(Locale.ROOT))) {
                throw BatchChecksumManifest.invalid("ZIP 包含无效路径或重复条目");
            }
            long size = entry.getSize();
            if (directory) {
                if (size != 0 || ++directoryCount > MAX_DIRECTORIES) {
                    throw BatchChecksumManifest.invalid("ZIP 包含无效目录或超过目录数量上限");
                }
                continue;
            }
            if (entries.size() >= LibraryFolderArchive.MAX_FILES + 1) {
                throw BatchChecksumManifest.invalid("ZIP 文件数量超出校验上限");
            }
            if (size < 0 || size > MAX_ARCHIVE - total) {
                throw tooLarge();
            }
            total += size;
            entries.put(name, entry);
        }
        return entries;
    }

    /** 上传流和清单流都以实际读取长度限制大小。@author WangYunL */
    private static void copyLimited(InputStream input, OutputStream output, long limit) throws IOException {
        byte[] bytes = new byte[BUFFER_SIZE];
        int count;
        while ((count = input.read(bytes)) != -1) {
            if (count > limit) {
                throw tooLarge();
            }
            output.write(bytes, 0, count);
            limit -= count;
        }
    }

    private static ResponseStatusException tooLarge() {
        return new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "ZIP 或 SHA-256 清单超过校验大小限制");
    }

    /** 单项校验结果。@author WangYunL */
    enum Status {
        /** 与清单一致。 */
        MATCHED,
        /** 摘要不一致。 */
        MISMATCH,
        /** 清单指向的文件不存在。 */
        MISSING,
        /** ZIP 中存在未列入清单的文件。 */
        UNLISTED
    }

    /** 供接收方核对的单个条目。@author WangYunL */
    static final class Item {
        public final String name;
        public final Status status;
        public final String expected;
        public final String actual;

        Item(String name, Status status, String expected, String actual) {
            this.name = name;
            this.status = status;
            this.expected = expected;
            this.actual = actual;
        }
    }

    /** 只有所有文件都能与清单一一核对时才通过。@author WangYunL */
    static final class Verification {
        public final boolean matched;
        public final List<Item> items;
        public final String archiveSha256;

        Verification(List<Item> items, String archiveSha256) {
            this.items = items;
            this.archiveSha256 = archiveSha256;
            this.matched = items.stream().allMatch(item -> item.status == Status.MATCHED);
        }
    }
}
