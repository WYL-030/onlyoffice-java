package com.onlyoffice.editor.history;

import com.onlyoffice.config.OnlyOfficeProperties;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** 使用工作台独立密钥签发版本清单，避免与文档服务的会话密钥混用。@author WangYunL */
@Component
class EditorVersionArchiveSigner {
    private static final String ALGORITHM = "HmacSHA256";
    private static final int KEY_BYTES = 32;
    private static final byte[] PURPOSE = "onlyoffice-workspace/version-archive/v1\n".getBytes(StandardCharsets.US_ASCII);
    private final SecretKeySpec key;

    EditorVersionArchiveSigner(OnlyOfficeProperties properties) throws IOException {
        Path directory = Files.createDirectories(properties.getStorageDirectory().resolve("version-archive-signing"));
        key = new SecretKeySpec(loadKey(directory), ALGORITHM);
    }

    /** 文件锁仅覆盖首次初始化，重启后读取同一份密钥。@author WangYunL */
    private static byte[] loadKey(Path directory) throws IOException {
        Path path = directory.resolve("signing.key");
        try (FileChannel channel = FileChannel.open(directory.resolve("init.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
             FileLock ignored = channel.lock()) {
            if (!Files.exists(path)) {
                writeKey(directory, path);
            }
            if (Files.size(path) != KEY_BYTES) {
                throw new IOException("版本留档签名密钥长度无效");
            }
            return Files.readAllBytes(path);
        }
    }

    private static void writeKey(Path directory, Path path) throws IOException {
        byte[] value = new byte[KEY_BYTES];
        new SecureRandom().nextBytes(value);
        Path staged = Files.createTempFile(directory, "key-", ".tmp");
        try {
            Files.write(staged, value);
            try {
                Files.move(staged, path, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException failure) {
                Files.move(staged, path);
            }
        } finally {
            Files.deleteIfExists(staged);
        }
    }

    byte[] sign(byte[] manifest) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            mac.update(PURPOSE);
            return Base64.getUrlEncoder().withoutPadding().encode(mac.doFinal(manifest));
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("无法初始化版本留档签名", failure);
        }
    }

    boolean verify(byte[] manifest, byte[] signature) {
        return MessageDigest.isEqual(sign(manifest), signature);
    }
}
