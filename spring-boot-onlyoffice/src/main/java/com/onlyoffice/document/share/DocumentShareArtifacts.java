package com.onlyoffice.document.share;

import com.onlyoffice.config.OnlyOfficeProperties;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Set;
import java.util.regex.Pattern;

/** 保存分享时生成的固定 PDF，并定时释放失效链接占用的空间。@author WangYunL */
@Component
class DocumentShareArtifacts {
    private static final Logger LOG = LoggerFactory.getLogger(DocumentShareArtifacts.class);
    private static final Pattern PDF_NAME = Pattern.compile("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}\\.pdf");
    private final Path directory;
    private final DocumentShareStore records;

    DocumentShareArtifacts(OnlyOfficeProperties properties, DocumentShareStore records) throws IOException {
        this.records = records;
        this.directory = Files.createDirectories(properties.getStorageDirectory().toAbsolutePath().normalize().resolve("shared-pdf"));
    }

    /** 先原子放置产物，再登记可用链接，登记失败时清理文件。@author WangYunL */
    synchronized void publish(String owner, String digest, DocumentShareStore.Entry entry, ArtifactMove pdf)
        throws IOException {
        Path target = path(entry.getId());
        pdf.moveTo(target);
        try {
            records.insert(owner, digest, entry);
        } catch (RuntimeException failure) {
            remove(target);
            throw failure;
        }
    }

    /** 将已生成的本地水印副本原子移交给分享目录。@author WangYunL */
    @FunctionalInterface
    interface ArtifactMove {
        /**
         * 将成品移入最终附件位置。
         *
         * @param target 分享目录中的目标文件
         * @throws IOException 附件无法移入目标时抛出
         */
        void moveTo(Path target) throws IOException;
    }

    Path path(String id) {
        String name = id + ".pdf";
        if (!PDF_NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("分享文件标识无效");
        }
        return directory.resolve(name);
    }

    /** 与发布共用锁，数据库查询成功才删除已失效或未登记的产物。@author WangYunL */
    @Scheduled(initialDelay = 300000, fixedDelay = 900000)
    synchronized void purge() {
        try (DirectoryStream<Path> candidates = Files.newDirectoryStream(directory, "*.pdf")) {
            Set<String> live = records.activeIds(Instant.now());
            for (Path file : candidates) {
                String name = file.getFileName().toString();
                if (PDF_NAME.matcher(name).matches() && Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                    && !live.contains(name.substring(0, name.lastIndexOf('.')))) {
                    remove(file);
                }
            }
        } catch (IOException | RuntimeException failure) {
            LOG.warn("未能清理到期分享文件，本轮保留未处理文件，原因={}", failure.getClass().getSimpleName());
        }
    }

    private void remove(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException failure) {
            LOG.warn("分享文件暂未清理，将在下一轮重试");
        }
    }
}
