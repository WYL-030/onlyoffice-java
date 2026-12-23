package com.onlyoffice.document.version;

import com.onlyoffice.config.OnlyOfficeProperties;
import com.onlyoffice.document.storage.DocumentDigest;
import com.onlyoffice.document.storage.LocalDocumentStore;

import org.springframework.stereotype.Repository;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** 按文件与 SHA-256 保留已落盘内容，快照独立于编辑会话。@author WangYunL */
@Repository
public class DocumentRevisionArchive {
    private static final Pattern DIGEST = Pattern.compile("[0-9a-f]{64}");
    private final Path root;

    DocumentRevisionArchive(OnlyOfficeProperties properties) {
        this.root = properties.getStorageDirectory().toAbsolutePath().normalize().resolve("revision-archive");
    }

    /** 新内容校验通过后保留即将被替换的旧字节；相同内容的重复保存不产生新快照。@author WangYunL */
    public void beforeReplace(LocalDocumentStore.Document document, Path replacement) throws IOException {
        String digest = DocumentDigest.sha256(document.content());
        if (Files.size(document.content()) != Files.size(replacement) || !digest.equals(DocumentDigest.sha256(replacement))) {
            retain(document, digest);
        }
    }

    Path archived(LocalDocumentStore.Document document, String digest) {
        if (!validDigest(digest)) {
            return null;
        }
        Path entry = root.resolve(document.getId()).resolve(digest);
        return Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS) ? entry : null;
    }

    List<Path> list(LocalDocumentStore.Document document) throws IOException {
        List<Path> entries = new ArrayList<>();
        Path directory = root.resolve(document.getId());
        if (Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
            try (DirectoryStream<Path> paths = Files.newDirectoryStream(directory)) {
                for (Path entry : paths) {
                    if (validDigest(entry.getFileName().toString()) && Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS)) {
                        entries.add(entry);
                    }
                }
            }
        }
        return entries;
    }

    /** 同盘优先建立硬链接；不支持硬链接时用同目录暂存和原子发布。@author WangYunL */
    Path retain(LocalDocumentStore.Document document, String digest) throws IOException {
        Path existing = archived(document, digest);
        if (existing != null) {
            return existing;
        }
        Path directory = Files.createDirectories(root.resolve(document.getId()));
        Path target = directory.resolve(digest);
        try {
            return Files.createLink(target, document.content());
        } catch (IOException | UnsupportedOperationException linkFailure) {
            Path temp = Files.createTempFile(directory, ".revision-", ".tmp");
            try {
                Files.copy(document.content(), temp, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
                return Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE);
            } finally {
                Files.deleteIfExists(temp);
            }
        }
    }

    public static boolean validDigest(String value) {
        return value != null && DIGEST.matcher(value).matches();
    }

}
