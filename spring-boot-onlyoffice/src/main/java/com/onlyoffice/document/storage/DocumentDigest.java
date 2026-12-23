package com.onlyoffice.document.storage;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** 保存记录和归档文件共用 SHA-256，避免历史校验和写入的格式发生偏差。@author WangYunL */
public final class DocumentDigest {
    private static final int BUFFER_SIZE = 16384;
    private static final int HEX_BASE = 16;

    private DocumentDigest() {
    }

    public static String sha256(Path path) throws IOException {
        try (InputStream input = Files.newInputStream(path)) {
            return transfer(input, null, Long.MAX_VALUE).sha256;
        }
    }

    /** 复制与校验共用一次读取，返回实际写入附件的字节摘要。@author WangYunL */
    public static String copySha256(Path path, OutputStream output) throws IOException {
        try (InputStream input = Files.newInputStream(path)) {
            return transfer(input, output, Long.MAX_VALUE).sha256;
        }
    }

    /** 校验压缩包条目时限制实际解压字节数，不信任条目头中的大小。@author WangYunL */
    public static Measurement measure(InputStream input, long limit) throws IOException {
        return transfer(input, null, limit);
    }

    private static Measurement transfer(InputStream input, OutputStream output, long limit) throws IOException {
        MessageDigest digest = digest();
        byte[] buffer = new byte[BUFFER_SIZE];
        long total = 0;
        int count;
        while ((count = input.read(buffer)) != -1) {
            if (count > limit - total) {
                throw new IOException("文件内容超过校验大小限制");
            }
            total += count;
            digest.update(buffer, 0, count);
            if (output != null) {
                output.write(buffer, 0, count);
            }
        }
        return new Measurement(total, hex(digest.digest()));
    }

    /** 同一次读取对应的实际字节数和 SHA-256。@author WangYunL */
    public static final class Measurement {
        public final long bytes;
        public final String sha256;

        private Measurement(long bytes, String sha256) {
            this.bytes = bytes;
            this.sha256 = sha256;
        }
    }

    /** 对账号或分享凭证使用一致的 UTF-8 摘要表示。@author WangYunL */
    public static String sha256(String value) {
        return hex(digest().digest(value.getBytes(StandardCharsets.UTF_8)));
    }

    /** 供需要在写入时同步计算摘要的同包调用方使用。@author WangYunL */
    public static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException("无法初始化文档摘要", failure);
        }
    }

    /** 归档校验值使用统一的小写十六进制表示。@author WangYunL */
    public static String hex(byte[] bytes) {
        StringBuilder hex = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) {
            int octet = Byte.toUnsignedInt(value);
            hex.append(Character.forDigit(octet / HEX_BASE, HEX_BASE));
            hex.append(Character.forDigit(octet % HEX_BASE, HEX_BASE));
        }
        return hex.toString();
    }
}
