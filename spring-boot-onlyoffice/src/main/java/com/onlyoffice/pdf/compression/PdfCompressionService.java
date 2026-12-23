package com.onlyoffice.pdf.compression;

import com.onlyoffice.pdf.copy.PdfCopyService;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.concurrent.Semaphore;

/** 为已授权的 PDF 生成压缩候选，并以同一源快照的实际字节决定下载结果。@author WangYunL */
@Service
final class PdfCompressionService {
    private final PdfCopyService copies;
    private final Semaphore processing = new Semaphore(1);

    PdfCompressionService(PdfCopyService copies) {
        this.copies = copies;
    }

    Outcome compress(String id, Instant version, PdfCompressionProfile profile) throws IOException {
        if (!processing.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "正在压缩另一份 PDF，请稍后重试");
        }
        try {
            Summary summary = new Summary();
            PdfCopyService.Download copy = copies.createFromSnapshot(id, version, "-压缩副本",
                (source, pdf, target) -> write(source, pdf, target, profile, summary));
            return new Outcome(copy, summary.sourceBytes, summary.images);
        } finally {
            processing.release();
        }
    }

    private void write(Path source, PDDocument pdf, Path target, PdfCompressionProfile profile, Summary summary) throws IOException {
        summary.sourceBytes = Files.size(source);
        int pages = pdf.getNumberOfPages();
        if (profile != PdfCompressionProfile.LOSSLESS) {
            summary.images = new PdfCompressionImages().compress(pdf, profile);
        }
        pdf.save(target.toFile());
        if (Files.size(target) >= summary.sourceBytes) {
            Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
            summary.images = 0;
            return;
        }
        // 较小的候选仍须能打开并保留页面数量。@author WangYunL
        try (PDDocument result = Loader.loadPDF(target.toFile(), IOUtils.createTempFileOnlyStreamCache())) {
            if (result.getNumberOfPages() != pages) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "压缩副本核对未通过，请使用原文件");
            }
        }
    }

    /** 每次压缩的统计只在本次已验证快照内累积。@author WangYunL */
    private static final class Summary {
        long sourceBytes;
        int images;
    }

    /** 附件传输结束后关闭结果并回收暂存文件。@author WangYunL */
    static final class Outcome implements AutoCloseable {
        final PdfCopyService.Download download;
        final long sourceBytes;
        final int images;

        Outcome(PdfCopyService.Download download, long sourceBytes, int images) {
            this.download = download;
            this.sourceBytes = sourceBytes;
            this.images = images;
        }

        @Override
        public void close() {
            download.close();
        }
    }
}
