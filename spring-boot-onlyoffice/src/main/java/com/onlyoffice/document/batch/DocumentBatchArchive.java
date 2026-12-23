package com.onlyoffice.document.batch;

import com.onlyoffice.document.storage.DocumentDigest;
import com.onlyoffice.document.storage.LocalDocumentStore;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** 对已授权文件独立建立快照，生成完整 ZIP 后交给响应层。@author WangYunL */
@Service
public class DocumentBatchArchive {
    private static final Logger LOG = LoggerFactory.getLogger(DocumentBatchArchive.class);
    public static final int MAX_FILES = 20;
    static final long MAX_BYTES = 200L * 1024 * 1024;
    static final String CHECKSUMS = "SHA256SUMS.txt";
    static final String CHECKSUM_SEPARATOR = " *";
    static final Pattern ILLEGAL_ENTRY_CHARACTERS = Pattern.compile("[\\\\/:*?\"<>|\\p{Cntrl}\\p{Cf}]");
    private static final Pattern RESERVED = Pattern.compile("(?i)(?:CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(?:\\..*)?");
    private final LocalDocumentStore store;

    DocumentBatchArchive(LocalDocumentStore store) {
        this.store = store;
    }

    /** 检查快照实际大小，可预防下载期间文件被新的保存更新。@author WangYunL */
    Path build(List<LocalDocumentStore.Document> documents, boolean includeChecksums) throws IOException {
        List<Path> snapshots = new ArrayList<>(documents.size());
        Path archive = null;
        boolean ready = false;
        try {
            long size = 0;
            for (LocalDocumentStore.Document document : documents) {
                Path path = store.snapshot(document, key());
                snapshots.add(path);
                size += Files.size(path);
                if (size > MAX_BYTES) {
                    throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "本批文件总大小超过 200 MB");
                }
            }
            archive = Files.createFile(snapshots.get(0).resolveSibling(key() + ".snapshot"));
            write(archive, documents, snapshots, includeChecksums);
            ready = true;
            return archive;
        } finally {
            if (!ready && archive != null) {
                remove(archive);
            }
            for (Path snapshot : snapshots) {
                remove(snapshot);
            }
        }
    }

    private void write(Path target, List<LocalDocumentStore.Document> documents, List<Path> snapshots, boolean includeChecksums)
            throws IOException {
        Set<String> names = new HashSet<>(documents.size());
        StringBuilder checksums = includeChecksums ? new StringBuilder() : null;
        if (includeChecksums) {
            names.add(CHECKSUMS.toLowerCase(Locale.ROOT));
        }
        try (ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(target)), StandardCharsets.UTF_8)) {
            zip.setLevel(Deflater.NO_COMPRESSION);
            for (int index = 0; index < documents.size(); index++) {
                String name = uniqueName(documents.get(index).getName(), names);
                zip.putNextEntry(new ZipEntry(name));
                Path snapshot = snapshots.get(index);
                if (checksums != null) {
                    // 对写入条目的同一字节流计算摘要，使用包内最终名称。@author WangYunL
                    checksums.append(DocumentDigest.copySha256(snapshot, zip)).append(CHECKSUM_SEPARATOR).append(name).append('\n');
                } else {
                    Files.copy(snapshot, zip);
                }
                zip.closeEntry();
            }
            if (checksums != null) {
                zip.putNextEntry(new ZipEntry(CHECKSUMS));
                zip.write(checksums.toString().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
    }

    /** 保留原文件名和扩展名，处理路径字符、Windows 保留名及大小写等价的重名。@author WangYunL */
    private String uniqueName(String original, Set<String> used) {
        String name = ILLEGAL_ENTRY_CHARACTERS.matcher(original).replaceAll("_");
        if (RESERVED.matcher(name).matches()) {
            name = "_" + name;
        }
        int dot = name.lastIndexOf('.');
        String stem = name.substring(0, dot);
        String suffix = name.substring(dot);
        String result = name;
        for (int number = 2; !used.add(result.toLowerCase(Locale.ROOT)); number++) {
            result = stem + " (" + number + ")" + suffix;
        }
        return result;
    }

    private static String key() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    void remove(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException failure) {
            LOG.warn("批量下载暂存文件删除失败，应用重启时将再次清理");
        }
    }
}
