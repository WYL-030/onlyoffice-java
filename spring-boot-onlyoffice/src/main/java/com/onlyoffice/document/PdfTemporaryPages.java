package com.onlyoffice.document;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Semaphore;

/** 从浏览器正在预览的 PDF 提取指定页面，输入和结果均不进入文件库。@author WangYunL */
@Service
final class PdfTemporaryPages {
    private static final long MAX_BYTES = 48L * 1024 * 1024;
    private final Semaphore processing = new Semaphore(1);

    /** 临时取页仍受输入和输出大小限制，可按来源用途启用导航。@author WangYunL */
    void extract(MultipartFile pdf, String range, Path output, boolean navigation, boolean pageLabels) throws IOException {
        if (pdf.isEmpty()) {
            throw PdfPagePlan.invalid("缺少要提取的预览 PDF");
        }
        requireSize(pdf.getSize());
        List<Integer> pages = PdfPagePlan.extractPages(range);
        if (!processing.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "已有 PDF 正在提取页面，请稍后重试");
        }
        try {
            copy(pdf, pages, output, navigation, pageLabels);
        } finally {
            processing.release();
        }
    }

    private static void copy(MultipartFile pdf, List<Integer> pages, Path output, boolean navigation, boolean pageLabels)
        throws IOException {
        Path source = Files.createTempFile("office-preview-pages-source-", ".pdf");
        try {
            pdf.transferTo(source);
            requireSize(Files.size(source));
            try (PDDocument original = PdfPageContent.open(source)) {
                PdfPageSelectionWriter.write(original, output, pages, navigation, pageLabels);
            }
            requireSize(Files.size(output));
        } finally {
            Files.deleteIfExists(source);
        }
    }

    private static void requireSize(long size) {
        if (size > MAX_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "选页输入和输出各最多 48 MiB");
        }
    }
}
