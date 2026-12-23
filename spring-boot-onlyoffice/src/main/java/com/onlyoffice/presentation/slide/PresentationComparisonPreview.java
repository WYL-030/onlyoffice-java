package com.onlyoffice.presentation.slide;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.onlyoffice.conversion.ConversionService;
import com.onlyoffice.conversion.ConversionSourceStore;
import com.onlyoffice.document.storage.DocumentDigest;
import com.onlyoffice.document.storage.LocalDocumentStore;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Semaphore;

/** 转换和原始序号信息从同一份快照产生，页数不符时拒绝交付以免错位。@author WangYunL */
@Service
public class PresentationComparisonPreview {
    private static final long MAX_PDF_BYTES = 48L * 1024 * 1024;
    private final ConversionSourceStore sources;
    private final ConversionService conversions;
    private final Semaphore processing = new Semaphore(2);

    PresentationComparisonPreview(ConversionSourceStore sources, ConversionService conversions) {
        this.sources = sources;
        this.conversions = conversions;
    }

    /** 可选检查与原始页序在转换前读取，保持预览位置可核对。@author WangYunL */
    Preview open(LocalDocumentStore.Document document, boolean includeNotes, boolean includeLinks, boolean inspectSlides) throws IOException {
        return open(document, includeNotes ? PresentationSlideMap.NotesMode.PREVIEW : PresentationSlideMap.NotesMode.NONE,
            includeLinks, inspectSlides, null);
    }

    /** 讲义依靠同一个源快照读取完整讲稿并核对可见页序号。@author WangYunL */
    public Preview openForHandout(LocalDocumentStore.Document document, boolean withNotes, String expectedRevision) throws IOException {
        return open(document, withNotes ? PresentationSlideMap.NotesMode.HANDOUT : PresentationSlideMap.NotesMode.NONE, false, false,
            expectedRevision);
    }

    /** 校验的是本次生成使用的冻结原稿，避免检查后的版本变化导致错页。@author WangYunL */
    public static void requireRevision(Path source, String expectedRevision) throws IOException {
        if (expectedRevision != null && !expectedRevision.equals(DocumentDigest.sha256(source))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "演示文稿已更新，请重新检查后生成问题页讲义");
        }
    }

    /** 批量检查只取原稿检查数据与讲稿状态，不生成或上传渲染副本。@author WangYunL */
    InspectionSnapshot inspectOnly(LocalDocumentStore.Document document) throws IOException {
        acquire();
        try (ConversionSourceStore.Source source = sources.registerDocument(document)) {
            PresentationSlideMap map = PresentationSlideMap.prepare(source.path, null, PresentationSlideMap.NotesMode.PREVIEW, false, true);
            return new InspectionSnapshot(map, DocumentDigest.sha256(source.path));
        } finally {
            processing.release();
        }
    }

    private void acquire() {
        if (!processing.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "幻灯片预览正在生成，请稍后重试");
        }
    }

    private Preview open(LocalDocumentStore.Document document, PresentationSlideMap.NotesMode notesMode,
                         boolean includeLinks, boolean inspectSlides, String expectedRevision) throws IOException {
        acquire();
        Path copy = sources.createPresentationFile();
        try (ConversionSourceStore.Source source = sources.registerDocument(document)) {
            requireRevision(source.path, expectedRevision);
            // 同一签名来源同时提供备注、链接、页序和渲染页面。@author WangYunL
            PresentationSlideMap mapping = PresentationSlideMap.prepare(source.path, copy, notesMode, includeLinks, inspectSlides);
            // 只对放映前检查提供原始快照身份，隐藏页规范化副本不参与版本判断。@author WangYunL
            String revision = inspectSlides ? DocumentDigest.sha256(source.path) : null;
            return verify(conversion(source, copy, mapping.normalized), mapping, revision);
        } finally {
            sources.removeFile(copy);
            processing.release();
        }
    }

    private ConversionService.Result conversion(ConversionSourceStore.Source original, Path copy, boolean normalized) throws IOException {
        if (!normalized) {
            return conversions.presentationComparisonPdf(original);
        }
        try (InputStream input = Files.newInputStream(copy);
             ConversionSourceStore.Source source = sources.registerPresentationPreview(original.name, input)) {
            return conversions.presentationComparisonPdf(source);
        }
    }

    private Preview verify(ConversionService.Result result, PresentationSlideMap map, String revision) {
        boolean ready = false;
        try {
            if (Files.size(result.path) > MAX_PDF_BYTES) {
                throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "幻灯片预览超过 48 MiB");
            }
            try (PDDocument pdf = Loader.loadPDF(result.path.toFile(), IOUtils.createTempFileOnlyStreamCache())) {
                if (pdf.getNumberOfPages() != map.count) {
                    throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "渲染页数与幻灯片数量不符，无法保证位置对应");
                }
            }
            ready = true;
            return new Preview(result, map, revision);
        } catch (IOException failure) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "文档服务返回的幻灯片预览无法读取", failure);
        } finally {
            if (!ready) {
                result.close();
            }
        }
    }

    /** 保存检查清单及其对应的原稿摘要。@author WangYunL */
    static final class InspectionSnapshot {
        final PresentationSlideMap mapping;
        final String revision;

        private InspectionSnapshot(PresentationSlideMap mapping, String revision) {
            this.mapping = mapping;
            this.revision = revision;
        }
    }

    /** HTTP 控制层完成传输后关闭本次生成的 PDF。@author WangYunL */
    public static final class Preview implements Closeable {
        /** 用于比较的 PDF 预览文件，仅供内部处理，不写入 JSON。@author WangYunL 2026-12-23 */
        @JsonIgnore
        public final ConversionService.Result pdf;
        @JsonIgnore
        public final PresentationSlideMap mapping;
        final String revision;

        Preview(ConversionService.Result pdf, PresentationSlideMap mapping, String revision) {
            this.pdf = pdf;
            this.mapping = mapping;
            this.revision = revision;
        }

        @Override
        public void close() {
            pdf.close();
        }
    }
}
