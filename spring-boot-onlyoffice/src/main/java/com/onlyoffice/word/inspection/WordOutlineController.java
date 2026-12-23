package com.onlyoffice.word.inspection;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.storage.DocumentFormat;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.report.ReportDocumentAccess;
import com.onlyoffice.security.SessionIdentity;
import com.onlyoffice.web.DownloadResponses;
import com.onlyoffice.word.copy.WordExternalLinkCopy;
import com.onlyoffice.word.copy.WordFontCopies;
import com.onlyoffice.word.copy.WordFontReplacement;
import com.onlyoffice.word.copy.WordFontReplacementScan;
import com.onlyoffice.word.copy.WordLiteralCopy;
import com.onlyoffice.word.copy.WordLiteralParagraphs;
import com.onlyoffice.word.copy.WordLiteralReplacement;
import com.onlyoffice.word.copy.WordPictureAltCopy;
import com.onlyoffice.word.markdown.WordMarkdownArchive;

import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import javax.servlet.http.HttpServletResponse;

/** 为可读取的 DOCX 提供独立的大纲检查。@author WangYunL */
@RestController
@RequestMapping("/api/documents/{id:[0-9a-f-]{36}}/word-outline")
class WordOutlineController {
    private final LocalDocumentStore store;
    private final ReportDocumentAccess access;
    private final WordOutlineInspection outline;
    private final WordExternalLinkCopy linkCopy;
    private final WordPictureAltCopy pictureAltCopy;
    private final WordLiteralCopy literalCopy;
    private final WordFontCopies fontCopies;
    private final WordMarkdownArchive archives;

    /**
     * 注册原有大纲操作和图文章节下载。
     *
     * @param store 文件库
     * @param access 报告读取权限
     * @param outline 大纲与章节范围
     * @param linkCopy 外链处理
     * @param pictureAltCopy 替代文字副本
     * @param literalCopy 文字替换副本
     * @param fontCopies 字体副本
     * @param archives 图文归档服务
     * @author WangYunL
     * @since 2026-12-20
     */
    WordOutlineController(LocalDocumentStore store, ReportDocumentAccess access, WordOutlineInspection outline,
                          WordExternalLinkCopy linkCopy, WordPictureAltCopy pictureAltCopy, WordLiteralCopy literalCopy,
                          WordFontCopies fontCopies, WordMarkdownArchive archives) {
        this.store = store;
        this.access = access;
        this.outline = outline;
        this.linkCopy = linkCopy;
        this.pictureAltCopy = pictureAltCopy;
        this.literalCopy = literalCopy;
        this.fontCopies = fontCopies;
        this.archives = archives;
    }

    @GetMapping
    ResponseEntity<List<WordOutlineInspection.Entry>> inspect(@PathVariable("id") String id) throws IOException {
        WordOutlineInspection.Result result = outline.inspect(source(id));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .header("X-Office-Word-Outline-Revision", result.revision).body(result.entries);
    }

    /** 只为当前有权限的 DOCX 标题签发临时定位会话。@author WangYunL */
    @PostMapping("/locate")
    ResponseEntity<Map<String, Object>> locate(@PathVariable("id") String id, @RequestBody JsonNode options) throws IOException {
        JsonNode number = options.path("number");
        if (!number.isIntegralNumber() || !number.canConvertToInt()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "标题序号须为整数");
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(outline.locate(source(id), options.path("revision").asText(), number.intValue()));
    }

    /** 下载对应大纲版本下的章节文字。@author WangYunL */
    @GetMapping("/section-text")
    ResponseEntity<byte[]> section(@PathVariable("id") String id, @RequestParam("number") int number,
                                  @RequestParam("revision") String revision,
                                  @RequestParam(value = "format", defaultValue = "txt") String format,
                                  @RequestParam(value = "includeSubsections", defaultValue = "true") boolean includeSubsections) throws IOException {
        LocalDocumentStore.Document file = source(id);
        WordOutlineExportFormat output = WordOutlineExportFormat.read(format);
        byte[] text = outline.sectionText(file, revision, number, includeSubsections, output);
        String stem = file.getName().substring(0, file.getName().lastIndexOf('.'));
        String disposition = ContentDisposition.attachment().filename(stem + "-章节" + number + "." + output.extension, StandardCharsets.UTF_8)
            .build().toString();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header(HttpHeaders.CONTENT_DISPOSITION, disposition)
            .contentType(MediaType.parseMediaType(output.contentType)).body(text);
    }

    /**
     * 按同一快照导出所选章节，含图格式由图文归档服务复核权限并限制并发数。
     *
     * @param id 源 DOCX 标识
     * @param options 快照版本、章节顺序、子章节范围和格式
     * @param response 章节 ZIP 响应
     * @throws IOException 归档生成或发送失败
     * @author WangYunL
     * @since 2026-12-20
     */
    @PostMapping("/section-text/batch")
    void sectionArchive(@PathVariable("id") String id, @RequestBody JsonNode options, HttpServletResponse response) throws IOException {
        LocalDocumentStore.Document file = source(id);
        WordOutlineSectionArchive archive = WordOutlineSectionArchive.read(options);
        if (archive.includeImages) {
            archives.download(id, archive, response);
            return;
        }
        Path target = Files.createTempFile("office-word-sections-", ".zip");
        try {
            outline.sectionArchive(file, archive, target);
            DownloadResponses.sendAttachment(response, "Word-章节摘录.zip", "application/zip", target);
        } finally {
            Files.deleteIfExists(target);
        }
    }

    /** 返回与当前大纲版本一致的全文正文及直属章节统计。@author WangYunL */
    @GetMapping("/statistics")
    ResponseEntity<WordTextStatistics> statistics(@PathVariable("id") String id, @RequestParam("revision") String revision)
        throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(outline.statistics(source(id), revision));
    }

    /** 列出与当前大纲版本一致的正文书签。@author WangYunL */
    @GetMapping("/bookmarks")
    ResponseEntity<List<WordSavedBookmarks.Entry>> bookmarks(@PathVariable("id") String id,
                                                           @RequestParam("revision") String revision) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(outline.bookmarks(source(id), revision));
    }

    /** 返回同一次检查版本对应的链接及可定位的内部书签。@author WangYunL */
    @GetMapping("/links")
    ResponseEntity<List<WordLinkInventory.Link>> links(@PathVariable("id") String id,
                                                      @RequestParam("revision") String revision) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(outline.links(source(id), revision));
    }

    /** 返回当前文件版本的批注讨论清单。@author WangYunL */
    @GetMapping("/comments")
    ResponseEntity<List<WordCommentInventory.ThreadEntry>> comments(@PathVariable("id") String id,
                                                                  @RequestParam("revision") String revision) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(outline.comments(source(id), revision));
    }

    /** 展示源文件中保存的域指令和标志。@author WangYunL */
    @GetMapping("/fields")
    ResponseEntity<List<WordFieldInventory.Entry>> fields(@PathVariable("id") String id, @RequestParam("revision") String revision)
        throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(outline.fields(source(id), revision));
    }

    /** 当前版本的正文域可在只读副本内定位。@author WangYunL */
    @PostMapping("/fields/locate")
    ResponseEntity<Map<String, Object>> locateField(@PathVariable("id") String id, @RequestBody JsonNode options) throws IOException {
        JsonNode number = options.path("number");
        if (!number.isIntegralNumber() || !number.canConvertToInt()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "域序号须为整数");
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(outline.locateField(source(id), options.path("revision").asText(), number.intValue()));
    }

    /** 读取同一已保存 DOCX 中的图片说明清单。@author WangYunL */
    @GetMapping("/pictures")
    ResponseEntity<WordPictureInventory> pictures(@PathVariable("id") String id, @RequestParam("revision") String revision)
        throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(outline.pictures(source(id), revision));
    }

    /** 为正文或正文表格的图片段落签发只读定位。@author WangYunL */
    @PostMapping("/pictures/locate")
    ResponseEntity<Map<String, Object>> locatePicture(@PathVariable("id") String id, @RequestBody JsonNode options) throws IOException {
        JsonNode number = options.path("number");
        if (!number.isIntegralNumber() || !number.canConvertToInt()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "图片序号须为整数");
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(outline.locatePicture(source(id), options.path("revision").asText(), number.intValue()));
    }

    /** 读取 Word 快照中保存的字体声明。@author WangYunL */
    @GetMapping("/fonts")
    ResponseEntity<List<WordFontInventory.Entry>> fonts(@PathVariable("id") String id) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(outline.fonts(source(id)));
    }

    /** 按授权快照统计选定字体的可替换声明与主题覆盖。@author WangYunL */
    @PostMapping("/fonts/replacement-preview")
    ResponseEntity<WordFontReplacementScan.Report> previewFontReplacement(@PathVariable("id") String id,
            @RequestBody JsonNode options) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(fontCopies.preview(source(id), WordFontReplacement.read(options)));
    }

    /** 确认预览后写出独立字体替换附件。@author WangYunL */
    @PostMapping("/fonts/replacement-copy")
    void downloadFontReplacement(@PathVariable("id") String id, @RequestBody JsonNode options, HttpServletResponse response)
        throws IOException {
        LocalDocumentStore.Document file = source(id);
        Path output = Files.createTempFile("docx-font-replacement-", ".docx");
        try {
            fontCopies.write(file, WordFontReplacement.read(options), output);
            String stem = file.getName().substring(0, file.getName().lastIndexOf('.'));
            DownloadResponses.sendAttachment(response, stem + "-字体替换副本.docx", DocumentFormat.DOCX.mediaType(), output);
        } finally {
            Files.deleteIfExists(output);
        }
    }

    /** 按正文大纲版本读取控件清单或定位正文控件。@author WangYunL */
    @GetMapping("/controls")
    ResponseEntity<List<WordControlInventory.Entry>> controls(@PathVariable("id") String id,
                                                                 @RequestParam("revision") String revision) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(outline.controls(source(id), revision));
    }

    @PostMapping("/controls/locate")
    ResponseEntity<Map<String, Object>> locateControl(@PathVariable("id") String id, @RequestBody JsonNode options) throws IOException {
        JsonNode number = options.path("number");
        if (!number.isIntegralNumber() || !number.canConvertToInt()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "内容控件序号须为整数");
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(outline.locateControl(source(id), options.path("revision").asText(), number.intValue()));
    }

    /** 为已保存批注的原文锚点签发独立只读预览。@author WangYunL */
    @PostMapping("/comments/locate")
    ResponseEntity<Map<String, Object>> locateComment(@PathVariable("id") String id, @RequestBody JsonNode options) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(outline.locateComment(source(id), options.path("revision").asText(), options.path("id").asText()));
    }

    /** 定位原有书签，保留权限和版本校验。@author WangYunL */
    @PostMapping("/bookmarks/locate")
    ResponseEntity<Map<String, Object>> locateBookmark(@PathVariable("id") String id, @RequestBody JsonNode options) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(outline.locateBookmark(source(id), options.path("revision").asText(), options.path("name").asText()));
    }

    /** 按大纲版本取消外部超链接并下载独立 DOCX。@author WangYunL */
    @PostMapping("/links/external-copy")
    void downloadExternalLinkCopy(@PathVariable("id") String id, @RequestBody JsonNode options, HttpServletResponse response)
        throws IOException {
        Path target = Files.createTempFile("office-word-unlink-", ".docx");
        try {
            int removed = linkCopy.write(source(id), options.path("revision").asText(""), target);
            response.setHeader("X-Office-Removed-Links", Integer.toString(removed));
            DownloadResponses.sendAttachment(response, "Word-去除外链副本.docx", DocumentFormat.DOCX.mediaType(), target);
        } finally {
            Files.deleteIfExists(target);
        }
    }

    /** 在图片说明检查完成后交付同版本的修正副本。@author WangYunL */
    @PostMapping("/pictures/alt-text-copy")
    void downloadPictureAltCopy(@PathVariable("id") String id, @RequestBody JsonNode options, HttpServletResponse response)
        throws IOException {
        Path target = Files.createTempFile("office-word-alt-text-", ".docx");
        try {
            pictureAltCopy.write(source(id), options, target);
            DownloadResponses.sendAttachment(response, "Word-补充替代文字副本.docx", DocumentFormat.DOCX.mediaType(), target);
        } finally {
            Files.deleteIfExists(target);
        }
    }

    /** 使用请求体提交查找词，按原稿权限返回匹配上下文。@author WangYunL */
    @PostMapping("/text-replacement/preview")
    ResponseEntity<WordLiteralParagraphs.Report> previewReplacement(@PathVariable("id") String id, @RequestBody JsonNode request)
        throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(literalCopy.inspect(source(id), WordLiteralReplacement.read(request)));
    }

    /** 确认后从预览版本生成可编辑的独立 DOCX。@author WangYunL */
    @PostMapping("/text-replacement/copy")
    void downloadReplacement(@PathVariable("id") String id, @RequestBody JsonNode request, HttpServletResponse response)
        throws IOException {
        LocalDocumentStore.Document file = source(id);
        WordLiteralReplacement replacement = WordLiteralReplacement.read(request);
        Path target = Files.createTempFile("office-word-text-replacement-", ".docx");
        try {
            literalCopy.write(file, replacement, target);
            String stem = file.getName().substring(0, file.getName().lastIndexOf('.'));
            DownloadResponses.sendAttachment(response, stem + "-文字替换副本.docx", DocumentFormat.DOCX.mediaType(), target);
        } finally {
            Files.deleteIfExists(target);
        }
    }

    private LocalDocumentStore.Document source(String id) throws IOException {
        LocalDocumentStore.Document file = store.require(id);
        SessionIdentity.requireRead(access, id, file.isInternal());
        if (file.format() != DocumentFormat.DOCX) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "文档大纲检查支持 DOCX");
        }
        return file;
    }
}
