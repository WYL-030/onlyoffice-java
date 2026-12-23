package com.onlyoffice.presentation.handout;

import com.onlyoffice.conversion.ConversionSourceStore;
import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.report.ReportDocumentAccess;
import com.onlyoffice.security.SessionIdentity;
import com.onlyoffice.web.DownloadResponses;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Semaphore;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.servlet.http.HttpServletResponse;

/** 将已授权且版本相符的讲义逐份生成，归档包含检查清单和导出结果。@author WangYunL */
@Service
class PresentationHandoutArchive {
    private static final long PDF_BYTES = 160L * 1024 * 1024;
    private final ConversionSourceStore sources;
    private final LocalDocumentStore store;
    private final ReportDocumentAccess reports;
    private final PresentationHandoutService handouts;
    private final Semaphore processing = new Semaphore(1);

    PresentationHandoutArchive(ConversionSourceStore sources, LocalDocumentStore store, ReportDocumentAccess reports,
                               PresentationHandoutService handouts) {
        this.sources = sources;
        this.store = store;
        this.reports = reports;
        this.handouts = handouts;
    }

    void download(PresentationHandoutArchiveRequest request, HttpServletResponse response) throws IOException {
        if (!processing.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "已有问题页讲义归档正在生成");
        }
        try {
            Path archive = sources.createResultFile();
            try {
                int exported = build(request, archive);
                response.setHeader("X-Office-Handouts-Exported", Integer.toString(exported));
                DownloadResponses.sendAttachment(response, "PPTX-问题页讲义.zip", "application/zip", archive);
            } finally {
                sources.removeFile(archive);
            }
        } finally {
            processing.release();
        }
    }

    private int build(PresentationHandoutArchiveRequest request, Path archive) throws IOException {
        StringBuilder results = new StringBuilder("\uFEFF");
        PresentationHandoutArchiveRequest.appendRow(results, "文件标识", "讲义文件", "导出结果");
        long remaining = PDF_BYTES;
        int exported = 0;
        int number = 0;
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(archive), StandardCharsets.UTF_8)) {
            zip.setLevel(0);
            for (PresentationHandoutArchiveRequest.Item item : request.items) {
                Path pdf = sources.createResultFile();
                try {
                    Outcome result = prepare(item, pdf, ++number, remaining);
                    if (result.entry != null) {
                        zip.putNextEntry(new ZipEntry(result.entry));
                        Files.copy(pdf, zip);
                        zip.closeEntry();
                        remaining -= result.bytes;
                        exported++;
                    }
                    PresentationHandoutArchiveRequest.appendRow(results, item.id,
                        result.entry == null ? "" : result.entry, result.message);
                } finally {
                    sources.removeFile(pdf);
                }
            }
            writeText(zip, "检查清单.csv", request.checklist);
            writeText(zip, "导出结果.csv", results.toString());
        }
        return exported;
    }

    private Outcome prepare(PresentationHandoutArchiveRequest.Item item, Path output, int number, long remaining) {
        try {
            LocalDocumentStore.Document file = store.require(item.id);
            SessionIdentity.requireRead(reports, item.id, file.isInternal());
            if (file.format() != DocumentFormat.PPTX) {
                return new Outcome(null, 0, "格式不支持");
            }
            if (remaining == 0) {
                return new Outcome(null, 0, "归档空间不足，请分批导出");
            }
            handouts.generate(file, item.options, output);
            long size = Files.size(output);
            if (size > remaining) {
                return new Outcome(null, 0, "归档空间不足，请分批导出");
            }
            String name = file.getName().substring(0, file.getName().lastIndexOf('.')).replaceAll("[\\p{Cntrl}<>:\"/\\\\|?*]", "_");
            return new Outcome(number + "-" + name + "-问题页讲义.pdf", size, "已生成");
        } catch (ResponseStatusException failure) {
            return new Outcome(null, 0, publicReason(failure));
        } catch (IOException failure) {
            return new Outcome(null, 0, "无法生成该文件的讲义");
        }
    }

    private static String publicReason(ResponseStatusException failure) {
        HttpStatus status = failure.getStatus();
        return status == HttpStatus.FORBIDDEN || status == HttpStatus.NOT_FOUND ? "文件不存在或无读取权限" : failure.getReason();
    }

    private static void writeText(ZipOutputStream zip, String entry, String text) throws IOException {
        zip.putNextEntry(new ZipEntry(entry));
        zip.write(text.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    /** 各份讲义独立保存成功或失败状态。@author WangYunL */
    private static final class Outcome {
        private final String entry;
        private final long bytes;
        private final String message;

        private Outcome(String entry, long bytes, String message) {
            this.entry = entry;
            this.bytes = bytes;
            this.message = message;
        }
    }
}
