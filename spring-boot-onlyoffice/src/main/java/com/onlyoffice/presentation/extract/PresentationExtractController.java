package com.onlyoffice.presentation.extract;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.conversion.ConversionSourceStore;
import com.onlyoffice.document.DocumentConversionCatalog;
import com.onlyoffice.document.storage.DocumentDigest;
import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.presentation.slide.PresentationSlideMap;
import com.onlyoffice.web.DownloadResponses;

import org.apache.poi.ooxml.POIXMLException;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Semaphore;
import javax.servlet.http.HttpServletResponse;

/**
 * 按已读取的 PPTX 版本输出独立可编辑副本，源文档保持不变。
 * @author WangYunL
 * @since 2026-12-20
 */
@RestController
class PresentationExtractController {
    private final DocumentConversionCatalog catalog;
    private final ConversionSourceStore sources;
    private final Semaphore processing = new Semaphore(1);

    /**
     * 装配普通文档授权与快照服务。
     * @param catalog 授权文件目录
     * @param sources 转换快照服务
     * @author WangYunL 2026-12-20
     */
    PresentationExtractController(DocumentConversionCatalog catalog, ConversionSourceStore sources) {
        this.catalog = catalog;
        this.sources = sources;
    }

    /**
     * 发送完整生成并已重读的副本，异常时也回收临时文件和并发额度。
     * @param id 文件标识
     * @param request 已确认页码、原稿摘要及备注选项
     * @param response 下载响应
     * @throws IOException 文件读写失败
     * @author WangYunL 2026-12-20
     */
    @PostMapping("/api/onlyoffice/conversion/{id:[0-9a-f-]{36}}/presentation-extract")
    void download(@PathVariable("id") String id, @RequestBody JsonNode request, HttpServletResponse response) throws IOException {
        LocalDocumentStore.Document file = catalog.requirePresentationMediaSource(id);
        PresentationExtractRequest selection = new PresentationExtractRequest(request);
        if (!processing.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "正在提取其他幻灯片，请稍后重试");
        }
        try (ConversionSourceStore.Source snapshot = sources.registerDocument(file)) {
            if (!selection.revision.equals(DocumentDigest.sha256(snapshot.path))) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "演示文稿已更新，请重新读取后选页");
            }
            Path output = Files.createTempFile("pptx-selected-", ".pptx");
            try {
                prepare(snapshot.path, output, selection);
                String name = catalog.requirePresentationMediaSource(id).getName();
                String title = name.substring(0, name.lastIndexOf('.')) + "-选页副本.pptx";
                DownloadResponses.sendAttachment(response, title, DocumentFormat.PPTX.mediaType(), output);
            } finally {
                Files.deleteIfExists(output);
            }
        } finally {
            processing.release();
        }
    }

    /**
     * 在有界源包内生成副本并核对可重新读取的实际页数。
     * @param input 版本匹配的源快照
     * @param output 临时输出
     * @param selection 有序选择
     * @author WangYunL 2026-12-20
     */
    private void prepare(Path input, Path output, PresentationExtractRequest selection) {
        try {
            PresentationSlideMap.validateArchive(input);
            PresentationExtractPackage.write(input, output, selection.pages, selection.keepNotes);
            PresentationSlideMap.validateArchive(output);
            try (InputStream bytes = Files.newInputStream(output); XMLSlideShow verified = new XMLSlideShow(bytes)) {
                if (verified.getSlides().size() != selection.pages.size()) {
                    throw new IOException("副本页数不符");
                }
            }
        } catch (IOException | IllegalArgumentException | POIXMLException failure) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "无法独立提取所选页，请检查文稿及跨页引用", failure);
        }
    }
}
