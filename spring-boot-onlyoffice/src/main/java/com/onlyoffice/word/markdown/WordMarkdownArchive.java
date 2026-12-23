package com.onlyoffice.word.markdown;

import com.onlyoffice.conversion.ConversionSourceStore;
import com.onlyoffice.document.DocumentConversionCatalog;
import com.onlyoffice.document.comparison.ComparisonDocxPackage;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.web.DownloadResponses;
import com.onlyoffice.word.inspection.WordOutlineInspection;
import com.onlyoffice.word.inspection.WordOutlineSectionArchive;
import com.onlyoffice.word.xml.WordInspectionXml;
import com.onlyoffice.word.xml.WordMarkPart;

import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Semaphore;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.servlet.http.HttpServletResponse;

/**
 * 将同一份 Word 保存快照中的 Markdown 正文与引用的图片作为独立压缩包交付。
 *
 * @author WangYunL
 * @since 2026-12-20
 */
@Service
public final class WordMarkdownArchive {
    private static final int MAX_ARCHIVES = 2;
    private final Semaphore slots = new Semaphore(MAX_ARCHIVES);
    private final DocumentConversionCatalog catalog;
    private final ConversionSourceStore sources;
    private final WordOutlineInspection outline;

    /**
     * 绑定文件权限、稳定快照及现有章节范围服务。
     *
     * @param catalog 文件库授权与类型检查
     * @param sources 转换来源快照
     * @param outline 大纲版本和章节读取服务
     * @author WangYunL
     * @since 2026-12-20
     */
    WordMarkdownArchive(DocumentConversionCatalog catalog, ConversionSourceStore sources, WordOutlineInspection outline) {
        this.catalog = catalog;
        this.sources = sources;
        this.outline = outline;
    }

    /**
     * 全文和章节共用并发额度。完整写入临时文件后再次核对来源读取资格。
     *
     * @param id 普通文件库的 DOCX 标识
     * @param selection 已校验的章节计划，传空表示全文
     * @param response 浏览器下载响应
     * @throws IOException 无法创建、发送或回收临时附件
     * @author WangYunL
     * @since 2026-12-20
     */
    public void download(String id, WordOutlineSectionArchive selection, HttpServletResponse response) throws IOException {
        LocalDocumentStore.Document file = catalog.requireMarkdownSource(id);
        if (!slots.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "正在导出其他图文压缩包，请稍后重试");
        }
        try {
            Path target = Files.createTempFile("office-markdown-", ".zip");
            try {
                prepare(file, selection, target);
                String name = catalog.requireMarkdownSource(id).getName();
                String suffix = selection == null ? "-Markdown图文.zip" : "-章节图文.zip";
                DownloadResponses.sendAttachment(response, name.substring(0, name.lastIndexOf('.')) + suffix, "application/zip", target);
            } finally {
                Files.deleteIfExists(target);
            }
        } finally {
            slots.release();
        }
    }

    /**
     * 让章节导出沿用大纲快照版本检查，全文使用打开时冻结的文件内容。
     *
     * @param file 已授权的 Word 文件
     * @param selection 章节选择，全文时为空
     * @param target 临时 ZIP 文件
     * @author WangYunL
     * @since 2026-12-20
     */
    private void prepare(LocalDocumentStore.Document file, WordOutlineSectionArchive selection, Path target) {
        try {
            if (selection == null) {
                writeDocument(file, target);
            } else {
                outline.sectionArchive(file, selection, target);
            }
        } catch (IOException | IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "无法生成图文压缩包，请检查 DOCX 正文和图片", invalid);
        }
    }

    /**
     * 固定使用根目录的 README.md 入口，图片相对路径与批量章节的链接一致。
     *
     * @param file 已授权的 DOCX
     * @param target 目标临时文件
     * @throws IOException 无法打开来源或写入图文包
     * @author WangYunL
     * @since 2026-12-20
     */
    private void writeDocument(LocalDocumentStore.Document file, Path target) throws IOException {
        try (ConversionSourceStore.Source snapshot = sources.registerDocument(file)) {
            ComparisonDocxPackage.validate(snapshot.path);
            try (ZipSecureFile original = new ZipSecureFile(snapshot.path.toFile());
                 ZipOutputStream archive = new ZipOutputStream(Files.newOutputStream(target))) {
                WordMarkPart body = new WordMarkPart(WordInspectionXml.body(original));
                WordMarkdownMedia media = new WordMarkdownMedia(original);
                WordMarkdownExport.Sections markdown = WordMarkdownExport.sections(original, body,
                    WordInspectionXml.styles(original), body.texts()).withMedia(media);
                byte[] text = markdown.render(0, body.paragraphCount());
                archive.putNextEntry(new ZipEntry("README.md"));
                archive.write(text);
                archive.closeEntry();
                media.writeTo(archive);
            }
        }
    }
}
