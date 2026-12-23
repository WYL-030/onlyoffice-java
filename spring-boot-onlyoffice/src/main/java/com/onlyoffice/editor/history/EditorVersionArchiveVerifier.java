package com.onlyoffice.editor.history;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onlyoffice.config.OnlyOfficeProperties;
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
import java.time.Instant;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.zip.CRC32;
import java.util.zip.CheckedInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** 只读取留档包的清单和文档条目，不解包到磁盘或导入文件库。@author WangYunL */
@Service
class EditorVersionArchiveVerifier {
    private static final int MANIFEST_LIMIT = 16 * 1024;
    private static final int SIGNATURE_LIMIT = 64;
    private static final int FILE_COUNT = 2;
    private static final int MAX_ENTRIES = FILE_COUNT + 2;
    private static final int BUFFER_SIZE = 8192;
    private static final String ORIGINAL = "original";
    private static final String REVISED = "revised";
    private static final long ZIP_OVERHEAD = 1024L * 1024L;
    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");
    private static final Pattern OFFICE_EXTENSION = Pattern.compile("docx|xlsx|pptx");
    private final ObjectMapper json;
    private final long fileLimit;
    private final EditorVersionArchiveSigner signer;

    EditorVersionArchiveVerifier(ObjectMapper json, OnlyOfficeProperties properties, EditorVersionArchiveSigner signer) {
        this.json = json;
        this.fileLimit = properties.maxFileSizeBytes();
        this.signer = signer;
    }

    /** 暂存只用于随机读取 ZIP 目录，响应结束前清理接收到的文件。@author WangYunL */
    Verification verify(InputStream input) throws IOException {
        return readArchive(input, this::verifiedEntries);
    }

    /** 再次验证原始包后，将选中的已核对条目交给文档发布流程，ZIP 始终保留在临时作用域。@author WangYunL */
    <T> T restore(InputStream input, String side, VerifiedFile<T> publish) throws IOException {
        if (!ORIGINAL.equals(side) && !REVISED.equals(side)) {
            throw invalid("请选择要恢复的原稿或新版");
        }
        int index = ORIGINAL.equals(side) ? 0 : 1;
        return readArchive(input, zip -> {
            Verification checked = verifiedEntries(zip);
            if (!checked.match) {
                throw invalid("两个稿件均与清单一致后才能恢复");
            }
            Check item = checked.files.get(index);
            try (InputStream original = zip.getInputStream(zip.getEntry(item.entry))) {
                return publish.copy(original, item);
            }
        });
    }

    /** 两侧均校验通过后，用同一个 ZIP 读取有序的两个条目。@author WangYunL */
    <T> T restorePair(InputStream input, VerifiedPair<T> publish) throws IOException {
        return readArchive(input, zip -> {
            Verification checked = verifiedEntries(zip);
            if (!checked.match) {
                throw invalid("两个稿件均与清单一致后才能恢复");
            }
            Check left = checked.files.get(0);
            Check right = checked.files.get(1);
            try (InputStream original = zip.getInputStream(zip.getEntry(left.entry));
                 InputStream revised = zip.getInputStream(zip.getEntry(right.entry))) {
                return publish.copy(original, left, revised, right);
            }
        });
    }

    private <T> T readArchive(InputStream input, ArchiveOperation<T> action) throws IOException {
        Path archive = Files.createTempFile("office-history-verify-", ".zip");
        try {
            try (OutputStream output = Files.newOutputStream(archive)) {
                copyLimited(input, output, fileLimit * 2 + ZIP_OVERHEAD);
            }
            try (ZipFile zip = openZip(archive)) {
                return action.run(zip);
            }
        } finally {
            Files.deleteIfExists(archive);
        }
    }

    private static ZipFile openZip(Path archive) {
        try {
            return new ZipFile(archive.toFile(), StandardCharsets.UTF_8);
        } catch (IOException | IllegalArgumentException failure) {
            throw invalid("无法读取版本留档包");
        }
    }

    private Verification verifiedEntries(ZipFile zip) {
        try {
            return verifyEntries(zip);
        } catch (IOException | IllegalArgumentException failure) {
            throw invalid("无法读取版本留档包或校验清单");
        }
    }

    /** 在单一临时 ZIP 作用域中读取校验数据。@author WangYunL */
    @FunctionalInterface
    private interface ArchiveOperation<T> {
        /**
         * 在 ZIP 打开期间执行业务读取。
         *
         * @param zip 本次请求的临时留档包
         * @return 校验或发布结果
         * @throws IOException 读取或发布失败
         * @author WangYunL
         */
        T run(ZipFile zip) throws IOException;
    }

    /** 发布端只接收已经校验的条目，输入流由留档服务关闭。@author WangYunL */
    @FunctionalInterface
    interface VerifiedFile<T> {
        /**
         * 使用核对后的文件字节建立独立副本。
         *
         * @param input 已验证条目的输入流
         * @param item 已验证的条目及预期大小
         * @return 新文件
         * @throws IOException 文件发布失败
         * @author WangYunL
         */
        T copy(InputStream input, Check item) throws IOException;
    }

    /** 两个流和各自校验信息按原稿、新版排序。@author WangYunL */
    @FunctionalInterface
    interface VerifiedPair<T> {
        /**
         * 准备并发布对应的文档副本。
         *
         * @param original 已校验原稿
         * @param left 原稿校验信息
         * @param revised 已校验新版
         * @param right 新版校验信息
         * @return 有序副本
         * @throws IOException 读取或发布失败
         * @author WangYunL
         */
        T copy(InputStream original, Check left, InputStream revised, Check right) throws IOException;
    }

    private Verification verifyEntries(ZipFile zip) throws IOException {
        if (zip.size() < 1 || zip.size() > MAX_ENTRIES) {
            throw invalid("版本留档包应只有两份稿件和一份清单");
        }
        Map<String, ZipEntry> entries = new LinkedHashMap<>(4);
        Enumeration<? extends ZipEntry> items = zip.entries();
        while (items.hasMoreElements()) {
            ZipEntry entry = items.nextElement();
            if (entry.isDirectory() || entries.putIfAbsent(entry.getName(), entry) != null) {
                throw invalid("版本留档包含目录或重名条目");
            }
        }
        ZipEntry summary = entries.remove(EditorVersionArchive.MANIFEST_NAME);
        if (summary == null || summary.getSize() > MANIFEST_LIMIT) {
            throw invalid("版本留档包缺少有效的校验清单");
        }
        byte[] content = readLimited(zip, summary, MANIFEST_LIMIT);
        String signature = signatureStatus(zip, entries.remove(EditorVersionArchive.SIGNATURE_NAME), content);
        JsonNode manifest = json.readTree(content);
        if (manifest == null) {
            throw invalid("校验清单格式无效");
        }
        JsonNode files = manifest.path("files");
        JsonNode format = manifest.path(EditorVersionArchive.FORMAT_VERSION_FIELD);
        boolean supportedVersion = format.isInt() && format.intValue() == EditorVersionArchive.FORMAT_VERSION;
        boolean validFileList = files.isArray() && files.size() == FILE_COUNT;
        if (!supportedVersion || !validFileList) {
            throw invalid("校验清单格式无效");
        }
        List<Check> results = new ArrayList<>(FILE_COUNT);
        results.add(check(zip, entries, files.get(0), "原稿"));
        results.add(check(zip, entries, files.get(1), "新版"));
        if (!entries.isEmpty()) {
            throw invalid("留档包包含未列入清单的文件");
        }
        return new Verification(results, signature);
    }

    /** 旧包只校验内容，带签名的包同时返回独立的签发校验结果。@author WangYunL */
    private String signatureStatus(ZipFile zip, ZipEntry entry, byte[] manifest) throws IOException {
        if (entry == null) {
            return "unsigned";
        }
        if (entry.getSize() > SIGNATURE_LIMIT) {
            return "invalid";
        }
        return signer.verify(manifest, readLimited(zip, entry, SIGNATURE_LIMIT)) ? "verified" : "invalid";
    }

    private static byte[] readLimited(ZipFile zip, ZipEntry entry, int limit) throws IOException {
        try (InputStream input = zip.getInputStream(entry)) {
            ByteArrayOutputStream content = new ByteArrayOutputStream();
            copyLimited(input, content, limit);
            return content.toByteArray();
        }
    }

    private Check check(ZipFile zip, Map<String, ZipEntry> entries, JsonNode row, String role) throws IOException {
        String name = row.path("entry").asText();
        String extension = row.path("fileType").asText();
        String digest = row.path("sha256").asText();
        JsonNode declared = row.path("bytes");
        boolean safeName = name.startsWith(role + "-") && name.endsWith("." + extension)
            && name.indexOf('/') < 0 && name.indexOf('\\') < 0;
        boolean validSize = declared.isIntegralNumber() && declared.canConvertToLong()
            && declared.asLong() >= 0 && declared.asLong() <= fileLimit;
        boolean validFormat = OFFICE_EXTENSION.matcher(extension).matches() && SHA256.matcher(digest).matches();
        boolean expectedRole = role.equals(row.path("role").asText());
        boolean valid = safeName && validSize && validFormat && expectedRole;
        if (!valid) {
            throw invalid("校验清单条目无效");
        }
        long expectedBytes = declared.asLong();
        ZipEntry entry = entries.remove(name);
        if (entry == null) {
            return new Check(role, name, "missing", expectedBytes, digest, null, null);
        }
        if (entry.getSize() > fileLimit) {
            return new Check(role, name, "mismatch", expectedBytes, digest, null, null);
        }
        try (CheckedInputStream input = new CheckedInputStream(zip.getInputStream(entry), new CRC32())) {
            // 即使声明大小不同，也读取受限字节并提供实际摘要供留档核对。@author WangYunL
            DocumentDigest.Measurement actual = DocumentDigest.measure(input, fileLimit);
            boolean crcMatches = entry.getCrc() == input.getChecksum().getValue();
            boolean matches = actual.bytes == expectedBytes && digest.equals(actual.sha256) && crcMatches;
            return new Check(role, name, matches ? "match" : "mismatch", expectedBytes, digest, actual, crcMatches);
        }
    }

    private static void copyLimited(InputStream input, OutputStream output, long limit) throws IOException {
        byte[] buffer = new byte[BUFFER_SIZE];
        long total = 0;
        int count;
        while ((count = input.read(buffer)) != -1) {
            if (count > limit - total) {
                throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "上传的留档包或清单超过大小限制");
            }
            output.write(buffer, 0, count);
            total += count;
        }
    }

    private static ResponseStatusException invalid(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }

    /** 分开返回每份稿件的校验结果，便于识别具体问题。@author WangYunL */
    static final class Verification {
        public final List<Check> files;
        public final boolean match;
        public final String signature;
        public final String verifiedAt;

        Verification(List<Check> files, String signature) {
            this.files = files;
            this.match = files.stream().allMatch(file -> "match".equals(file.status));
            this.signature = signature;
            this.verifiedAt = Instant.now().toString();
        }
    }

    /** 只返回条目与结果，不返回提交的文件内容。@author WangYunL */
    static final class Check {
        public final String role;
        public final String entry;
        public final String status;
        public final long expectedBytes;
        public final String expectedSha256;
        public final Long actualBytes;
        public final String actualSha256;
        public final Boolean crcMatches;

        Check(String role, String entry, String status, long expectedBytes, String expectedSha256,
              DocumentDigest.Measurement actual, Boolean crcMatches) {
            this.role = role;
            this.entry = entry;
            this.status = status;
            this.expectedBytes = expectedBytes;
            this.expectedSha256 = expectedSha256;
            this.actualBytes = actual == null ? null : actual.bytes;
            this.actualSha256 = actual == null ? null : actual.sha256;
            this.crcMatches = crcMatches;
        }
    }
}
