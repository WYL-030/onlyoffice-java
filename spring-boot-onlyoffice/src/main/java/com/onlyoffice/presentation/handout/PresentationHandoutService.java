package com.onlyoffice.presentation.handout;

import com.onlyoffice.conversion.ConversionSourceStore;
import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.presentation.slide.PresentationComparisonPreview;
import com.onlyoffice.presentation.slide.PresentationSlideMap;
import com.onlyoffice.web.DownloadResponses;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Semaphore;
import javax.servlet.http.HttpServletResponse;

/**
 * 绑定幻灯片原稿快照、选页及完整文字，按指定格式生成讲义附件。
 * @author WangYunL
 * @since 2026-12-19
 */
@Service
class PresentationHandoutService {
    private static final long MAX_BYTES = 64L * 1024 * 1024;
    private final ConversionSourceStore sources;
    private final PresentationComparisonPreview previews;
    private final PresentationHandoutPdf handout;
    private final Semaphore processing = new Semaphore(1);

    /**
     * 组织源快照、幻灯片渲染和讲义生成服务。
     * @param sources 临时文件与内容快照服务
     * @param previews 提供规范化页序和画面的渲染服务
     * @param handout PDF 讲义排版器
     * @author WangYunL
     * @since 2026-12-19
     */
    PresentationHandoutService(ConversionSourceStore sources, PresentationComparisonPreview previews, PresentationHandoutPdf handout) {
        this.sources = sources;
        this.previews = previews;
        this.handout = handout;
    }

    /**
     * 以可编辑的 Word 段落交付讲稿或提纲，成品生成后依照实际选页数返回。
     * @param file 已授权的演示文稿
     * @param request 用户的讲义设置
     * @param response 返回 DOCX 成品和所含幻灯片数的响应
     * @throws IOException 读取原稿、排版或发送附件失败
     * @author WangYunL
     * @since 2026-12-19
     */
    void exportWord(LocalDocumentStore.Document file, PresentationHandoutRequest request, HttpServletResponse response)
        throws IOException {
        if (!request.includeNotes && !request.outline) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Word 讲义支持幻灯片与备注、文字提纲两种版式");
        }
        PresentationHandoutWord.validatePaper(request.pageStyle);
        Path output = sources.createComparisonFile();
        try {
            int slideCount = generateWord(file, request, output);
            String suffix = request.outline ? "-文字提纲.docx" : "-备注讲义.docx";
            String name = file.getName().substring(0, file.getName().lastIndexOf('.')) + suffix;
            response.setHeader("X-Office-Handout-Slides", Integer.toString(slideCount));
            DownloadResponses.sendAttachment(response, name, DocumentFormat.DOCX.mediaType(), output);
        } finally {
            sources.removeFile(output);
        }
    }

    /**
     * 文字提纲直接读取冻结快照，备注版从同一份快照取得原始页序对应的画面与备注。
     * @param file 已授权的演示文稿
     * @param request 版式和页码范围
     * @param output 临时 DOCX 文件
     * @return 隐藏页筛选后实际导出的幻灯片数
     * @throws IOException 加载画面或写入文档失败
     * @author WangYunL
     * @since 2026-12-19
     */
    private int generateWord(LocalDocumentStore.Document file, PresentationHandoutRequest request, Path output) throws IOException {
        acquireProcessing();
        try {
            List<PresentationHandoutPdf.Slide> slides;
            if (request.outline) {
                slides = outlineSlides(file, request);
                PresentationHandoutWord.write(null, output, slides, request.pageStyle);
            } else {
                try (PresentationComparisonPreview.Preview preview = previews.openForHandout(file, true, request.expectedRevision);
                     PDDocument source = Loader.loadPDF(preview.pdf.path.toFile(), IOUtils.createTempFileOnlyStreamCache())) {
                    slides = request.slides(preview.mapping);
                    PresentationHandoutWord.write(source, output, slides, request.pageStyle);
                }
            }
            checkOutputSize(output);
            return slides.size();
        } finally {
            processing.release();
        }
    }

    /**
     * Markdown 复用文字提纲的快照、范围和生成额度。
     * @param file 原始演示文稿
     * @param request 提纲及选页设置
     * @param response 返回 Markdown 文本附件的响应
     * @throws IOException 读取或发送提纲失败
     * @author WangYunL
     * @since 2026-12-19
     */
    void exportMarkdown(LocalDocumentStore.Document file, PresentationHandoutRequest request, HttpServletResponse response)
        throws IOException {
        acquireProcessing();
        try {
            List<PresentationHandoutPdf.Slide> slides = outlineSlides(file, request);
            byte[] markdown = PresentationOutlineMarkdown.encode(slides);
            String name = file.getName().substring(0, file.getName().lastIndexOf('.')) + "-文字提纲.md";
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                .filename(name, StandardCharsets.UTF_8).build().toString());
            response.setHeader(HttpHeaders.CACHE_CONTROL, CacheControl.noStore().getHeaderValue());
            response.setHeader("X-Office-Outline-Slides", Integer.toString(slides.size()));
            response.setContentType("text/markdown;charset=UTF-8");
            response.setContentLength(markdown.length);
            response.getOutputStream().write(markdown);
        } finally {
            processing.release();
        }
    }

    /**
     * 输出单份讲义 PDF 并返回实际页数及缺字统计。
     * @param file 原始演示文稿
     * @param request 版式和选页设置
     * @param response 写入 PDF 的响应
     * @throws IOException 生成或发送讲义失败
     * @author WangYunL
     * @since 2026-12-19
     */
    void export(LocalDocumentStore.Document file, PresentationHandoutRequest request, HttpServletResponse response) throws IOException {
        Path output = sources.createResultFile();
        try {
            PresentationHandoutPdf.Result report = generate(file, request, output);
            long bytes = Files.size(output);
            String name = file.getName().substring(0, file.getName().lastIndexOf('.')) + "-讲义.pdf";
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                .filename(name, StandardCharsets.UTF_8).build().toString());
            response.setHeader(HttpHeaders.CACHE_CONTROL, CacheControl.noStore().getHeaderValue());
            response.setHeader("X-Office-Handout-Pages", Integer.toString(report.pages));
            response.setHeader("X-Office-Handout-Missing-Glyphs", Integer.toString(report.missingGlyphs));
            response.setContentType(MediaType.APPLICATION_PDF_VALUE);
            response.setContentLengthLong(bytes);
            Files.copy(output, response.getOutputStream());
        } finally {
            sources.removeFile(output);
        }
    }

    /**
     * 为单份和批量 PDF 共用生成额度、版式处理和版本校验。
     * @param file 原始演示文稿
     * @param request 讲义设置和原稿约束
     * @param output 临时 PDF 路径
     * @return 讲义页数和缺字统计
     * @throws IOException 生成或核对附件大小失败
     * @author WangYunL
     * @since 2026-12-19
     */
    PresentationHandoutPdf.Result generate(LocalDocumentStore.Document file, PresentationHandoutRequest request, Path output)
        throws IOException {
        acquireProcessing();
        try {
            PresentationHandoutPdf.Result report = prepare(file, request, output);
            checkOutputSize(output);
            return report;
        } finally {
            processing.release();
        }
    }

    /**
     * 发送前限制单份讲义文件大小。
     * @param output 已生成的 DOCX 或 PDF 文件
     * @throws IOException 无法读取文件大小
     * @throws ResponseStatusException 超过上限时返回 413
     * @author WangYunL
     * @since 2026-12-19
     */
    private static void checkOutputSize(Path output) throws IOException {
        if (Files.size(output) > MAX_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "讲义超过 64 MiB，请缩小导出范围");
        }
    }

    /**
     * 选择纯文字或带渲染画面的 PDF 讲义排版路径。
     * @param file 原始演示文稿
     * @param request 版式及选择范围
     * @param output 目标 PDF 路径
     * @return 生成的页数及缺字统计
     * @throws IOException 读取或排版失败
     * @author WangYunL
     * @since 2026-12-19
     */
    private PresentationHandoutPdf.Result prepare(LocalDocumentStore.Document file, PresentationHandoutRequest request, Path output)
        throws IOException {
        if (request.outline) {
            return handout.writeOutline(output, outlineSlides(file, request), request.pageStyle);
        }
        try (PresentationComparisonPreview.Preview preview = previews.openForHandout(file, request.includeNotes, request.expectedRevision);
             PDDocument source = Loader.loadPDF(preview.pdf.path.toFile(), IOUtils.createTempFileOnlyStreamCache())) {
            List<PresentationHandoutPdf.Slide> slides = request.slides(preview.mapping);
            return handout.write(source, output, slides, request.pageStyle, request.slidesPerSheet, request.includeNotes);
        }
    }

    /**
     * 尝试占用本机讲义生成额度。
     * @throws ResponseStatusException 已有导出任务时返回 429
     * @author WangYunL
     * @since 2026-12-19
     */
    private void acquireProcessing() {
        if (!processing.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "已有幻灯片讲义正在生成，请稍后重试");
        }
    }

    /**
     * 从同一份已核验版本的原稿中解析文字提纲。
     * @param file 原始演示文稿
     * @param request 页码、隐藏页及预期版本设置
     * @return 所选幻灯片的源页号和提纲内容
     * @throws IOException 读取冻结快照失败
     * @author WangYunL
     * @since 2026-12-19
     */
    private List<PresentationHandoutPdf.Slide> outlineSlides(LocalDocumentStore.Document file, PresentationHandoutRequest request)
        throws IOException {
        try (ConversionSourceStore.Source source = sources.registerDocument(file)) {
            PresentationComparisonPreview.requireRevision(source.path, request.expectedRevision);
            PresentationSlideMap map = PresentationSlideMap.prepare(source.path, null, PresentationSlideMap.NotesMode.OUTLINE, false, false);
            return request.slides(map);
        }
    }
}
