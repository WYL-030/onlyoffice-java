package com.onlyoffice.word.inspection;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.DocumentConversionCatalog;
import com.onlyoffice.word.markdown.WordMarkdownExport;
import com.onlyoffice.word.markdown.WordMarkdownMedia;
import com.onlyoffice.word.xml.WordOutlineHeadings;

import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** 校验章节批次并写入独立的 UTF-8 文本条目。@author WangYunL */
public final class WordOutlineSectionArchive {
    private static final int MAX_SECTIONS = 20;
    private static final long MAX_BYTES = 32L * 1024 * 1024;
    final String revision;
    final boolean includeSubsections;
    final WordOutlineExportFormat format;
    final boolean includeImages;
    private final Set<Integer> numbers;

    /**
     * 图文格式仍按 Markdown 文件生成各章，所有章节共享一个图片目录。
     *
     * @param revision 大纲快照摘要
     * @param includeSubsections 是否包含子章节
     * @param numbers 按选择顺序排列的标题序号
     * @param requested 请求中的格式标识
     * @author WangYunL
     * @since 2026-12-20
     */
    private WordOutlineSectionArchive(String revision, boolean includeSubsections, Set<Integer> numbers, String requested) {
        this.revision = revision;
        this.includeSubsections = includeSubsections;
        this.numbers = numbers;
        this.includeImages = DocumentConversionCatalog.MARKDOWN_ARCHIVE.equals(requested);
        this.format = includeImages ? WordOutlineExportFormat.MARKDOWN : WordOutlineExportFormat.read(requested);
    }

    /**
     * 校验章节参数，兼容原有 TXT 与单纯 Markdown 的请求。
     *
     * @param options 章节导出请求
     * @return 通过校验的章节归档计划
     * @author WangYunL
     * @since 2026-12-20
     */
    static WordOutlineSectionArchive read(JsonNode options) {
        JsonNode selection = options.path("numbers");
        JsonNode nested = options.path("includeSubsections");
        if (!selection.isArray() || selection.isEmpty() || selection.size() > MAX_SECTIONS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "每次请选择 1 至 " + MAX_SECTIONS + " 个标题");
        }
        if (!nested.isMissingNode() && !nested.isBoolean()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "包含子章节的选项必须为布尔值");
        }
        Set<Integer> numbers = new LinkedHashSet<>();
        for (JsonNode item : selection) {
            if (!item.isIntegralNumber() || !item.canConvertToInt() || item.intValue() < 1 || !numbers.add(item.intValue())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "标题序号须为不重复的正整数");
            }
        }
        String value = options.has("format") ? options.path("format").asText("") : "txt";
        return new WordOutlineSectionArchive(options.path("revision").asText(""), nested.asBoolean(true), numbers, value);
    }

    /**
     * 按勾选顺序写入章节和清单，最后仅追加本次正文实际引用的图片。
     *
     * @param outline 已定位标题的可见正文
     * @param original 同一源快照的 DOCX 包
     * @param target 本批次独立的临时压缩包
     * @throws IOException 无法读取来源或写入归档
     * @author WangYunL
     * @since 2026-12-20
     */
    void write(WordOutlineInspection.Outline outline, ZipSecureFile original, Path target) throws IOException {
        int[] boundaries = includeSubsections ? WordOutlineHeadings.chapterEnds(outline.headings) : null;
        WordMarkdownExport.Sections markdown = format == WordOutlineExportFormat.MARKDOWN ? outline.markdown(original) : null;
        WordMarkdownMedia media = includeImages ? new WordMarkdownMedia(original) : null;
        if (media != null) {
            markdown = markdown.withMedia(media);
        }
        long written = 0;
        StringBuilder manifest = new StringBuilder("\uFEFF序号\t文件名\t标题\r\n");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(target))) {
            for (int number : numbers) {
                String title = WordOutlineHeadings.label(outline.heading(number).title);
                String filename = "章节" + number + "." + format.extension;
                byte[] text = outline.render(number, boundaries, markdown);
                written += text.length;
                if (written > MAX_BYTES) {
                    throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "章节文本超过批次上限，请分批导出");
                }
                entry(zip, filename, text);
                manifest.append(number).append('\t').append(filename).append('\t').append(title).append("\r\n");
            }
            entry(zip, "章节清单.txt", manifest.toString().getBytes(StandardCharsets.UTF_8));
            if (media != null) {
                media.writeTo(zip);
            }
        }
    }

    private static void entry(ZipOutputStream zip, String filename, byte[] bytes) throws IOException {
        zip.putNextEntry(new ZipEntry(filename));
        zip.write(bytes);
        zip.closeEntry();
    }
}
