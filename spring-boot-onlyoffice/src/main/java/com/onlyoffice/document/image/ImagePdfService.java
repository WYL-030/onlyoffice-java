package com.onlyoffice.document.image;

import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.pdf.copy.PdfCopyService;
import com.onlyoffice.report.ReportDocumentAccess;
import com.onlyoffice.security.SessionIdentity;

import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.concurrent.Semaphore;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

/** 逐张读取有权限的图片，按顺序生成选定纸张规格的临时成品。@author WangYunL */
@Service
final class ImagePdfService {
    private static final long MAX_BYTES = 64L * 1024 * 1024;
    private static final long IMAGE_PIXELS = 20_000_000L;
    private static final long TOTAL_PIXELS = 80_000_000L;
    private static final int MAX_CONCURRENT = 2;
    private static final String PNG = "PNG";
    private static final String JPEG = "JPEG";
    private final LocalDocumentStore store;
    private final ReportDocumentAccess reports;
    private final Semaphore permits = new Semaphore(MAX_CONCURRENT);

    ImagePdfService(LocalDocumentStore store, ReportDocumentAccess reports) {
        this.store = store;
        this.reports = reports;
    }

    PdfCopyService.Download create(ImagePdfRequest request) throws IOException {
        if (!permits.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "图片转 PDF 正忙，请稍后重试");
        }
        Path target = null;
        boolean complete = false;
        try {
            target = Files.createTempFile("image-pdf-", ".pdf");
            write(request, target);
            checkSize(Files.size(target));
            complete = true;
            return new PdfCopyService.Download(target, "图片合并.pdf");
        } finally {
            permits.release();
            if (!complete && target != null) {
                Files.deleteIfExists(target);
            }
        }
    }

    private void write(ImagePdfRequest request, Path target) throws IOException {
        try (PDDocument output = new PDDocument(IOUtils.createTempFileOnlyStreamCache())) {
            PDDocumentOutline outline = request.bookmarks ? new PDDocumentOutline() : null;
            ImagePdfLayout layout = new ImagePdfLayout(output, request);
            long bytes = 0;
            long pixels = 0;
            for (ImagePdfRequest.Page page : request.pages) {
                LocalDocumentStore.Document file = store.require(page.fileId);
                SessionIdentity.requireRead(reports, file.getId(), file.isInternal());
                bytes += Files.size(file.content());
                checkSize(bytes);
                pixels += addImage(output, file, page.rotation, layout, outline, TOTAL_PIXELS - pixels);
            }
            if (outline != null) {
                output.getDocumentCatalog().setDocumentOutline(outline);
                outline.openNode();
            }
            output.save(target.toFile());
        }
    }

    /** JPEG 直接嵌入原编码流，PNG 解码前先核对尺寸和剩余像素额度。@author WangYunL */
    private static long addImage(PDDocument output, LocalDocumentStore.Document file, int rotation,
                                 ImagePdfLayout layout, PDDocumentOutline outline, long remainingPixels) throws IOException {
        String format = imageFormat(file.format());
        Path path = file.content();
        try (ImageInputStream source = ImageIO.createImageInputStream(path.toFile())) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(source);
            if (!readers.hasNext()) {
                throw unreadable(file);
            }
            ImageReader reader = readers.next();
            try {
                if (!format.equalsIgnoreCase(reader.getFormatName())) {
                    throw unreadable(file);
                }
                reader.setInput(source);
                long pixels = (long) reader.getWidth(0) * reader.getHeight(0);
                if (pixels > IMAGE_PIXELS || pixels > remainingPixels) {
                    throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "图片尺寸超过转换上限");
                }
                boolean jpeg = JPEG.equals(format);
                JpegExifOrientation orientation = jpeg ? JpegExifOrientation.read(reader) : JpegExifOrientation.NORMAL;
                PDImageXObject image = jpeg ? jpeg(output, path)
                    : LosslessFactory.createFromImage(output, reader.read(0));
                PDPageDestination destination = layout.draw(image, orientation, rotation);
                if (outline != null) {
                    addBookmark(outline, file.getName(), destination);
                }
                return pixels;
            } finally {
                reader.dispose();
            }
        } catch (IOException failure) {
            throw unreadable(file);
        }
    }

    private static String imageFormat(DocumentFormat format) {
        if (format == DocumentFormat.PNG) {
            return PNG;
        }
        if (format == DocumentFormat.JPG || format == DocumentFormat.JPEG) {
            return JPEG;
        }
        throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "图片转 PDF 支持 JPG、JPEG 和 PNG");
    }

    private static PDImageXObject jpeg(PDDocument pdf, Path path) throws IOException {
        try (InputStream input = Files.newInputStream(path)) {
            return JPEGFactory.createFromStream(pdf, input);
        }
    }

    /** 文件名作为目录标题，多图模式的书签可以定位到最终格位。@author WangYunL */
    private static void addBookmark(PDDocumentOutline outline, String title, PDPageDestination destination) {
        PDOutlineItem item = new PDOutlineItem();
        item.setTitle(title);
        item.setDestination(destination);
        outline.addLast(item);
    }

    private static void checkSize(long bytes) {
        if (bytes > MAX_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "图片合计或 PDF 成品超过 64 MB，请分批生成");
        }
    }

    private static ResponseStatusException unreadable(LocalDocumentStore.Document file) {
        return new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "无法解码图片「" + file.getName() + "」");
    }
}
