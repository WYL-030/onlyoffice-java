package com.onlyoffice.workbook.xml;

import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.Enumeration;

/** 读取实际解包字节后才创建工作簿对象，保留 POI 的压缩比校验。@author WangYunL */
public final class WorkbookArchiveBudget {
    public static final int MIB = 1024 * 1024;
    private static final int MAX_ZIP_ENTRIES = 1024;
    private static final int BUFFER_SIZE = 8192;

    private WorkbookArchiveBudget() {
    }

    public static void check(Path path, int maxExpandedMegabytes) throws IOException {
        try (ZipSecureFile zip = new ZipSecureFile(path.toFile())) {
            Enumeration<ZipArchiveEntry> entries = zip.getEntries();
            byte[] buffer = new byte[BUFFER_SIZE];
            long total = 0;
            int count = 0;
            while (entries.hasMoreElements()) {
                ZipArchiveEntry entry = entries.nextElement();
                if (++count > MAX_ZIP_ENTRIES) {
                    throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "工作簿包含的部件过多");
                }
                if (entry.isDirectory()) {
                    continue;
                }
                try (InputStream part = zip.getInputStream(entry)) {
                    int size;
                    while ((size = part.read(buffer)) != -1) {
                        total += size;
                        if (total > (long) maxExpandedMegabytes * MIB) {
                            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "工作簿解包后超过 " + maxExpandedMegabytes + " MB");
                        }
                    }
                }
            }
        }
    }
}
