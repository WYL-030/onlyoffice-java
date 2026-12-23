package com.onlyoffice.word.markdown;

import com.onlyoffice.word.xml.WordInspectionXml;
import com.onlyoffice.word.xml.WordSectionStories;

import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.io.DataInputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 仅解析 Word 主文档中的内部图片关系，限定可随 Markdown 导出的位图格式。
 *
 * @author WangYunL
 * @since 2026-12-20
 */
final class WordMarkdownImageParts {
    private static final String IMAGE = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/image";
    private static final String STRICT_IMAGE = "http://purl.oclc.org/ooxml/officeDocument/relationships/image";
    private static final String MEDIA = "word/media/";
    private static final String CURRENT_FOLDER = "./";
    private static final char REPLACEMENT = '\uFFFD';
    private static final String PNG_SUFFIX = ".png";
    private static final String GIF_SUFFIX = ".gif";
    private static final String PNG_HEADER = "\u0089PNG\r\n\u001A\n";
    private static final String JPEG_HEADER = "\u00FF\u00D8\u00FF";
    private static final int HEADER_SIZE = 12;
    private static final Pattern INVALID_PATH = Pattern.compile("[\\\\:?#\\p{Cc}]|(?:^|/)\\.{1,2}(?:/|$)|//");

    /** 仅提供包内关系校验方法。@author WangYunL @since 2026-12-20 */
    private WordMarkdownImageParts() {
    }

    /**
     * 复用有界的正文关系读取器。重复的关系编号视为歧义，不选择其中任何一项。
     *
     * @param source 同一份已授权的 DOCX 快照
     * @return 正文关系编号到包内图片的映射，不可用的关系不提供图片
     * @throws IOException 关系 XML 无法读取
     * @author WangYunL
     * @since 2026-12-20
     */
    static Map<String, ZipArchiveEntry> relationships(ZipSecureFile source) throws IOException {
        Document relations = WordInspectionXml.xml(source, WordSectionStories.RELS);
        Map<String, ZipArchiveEntry> entries = new HashMap<>(16);
        if (relations == null) {
            return entries;
        }
        for (Node node = relations.getDocumentElement().getFirstChild(); node != null; node = node.getNextSibling()) {
            if (!(node instanceof Element) || !"Relationship".equals(node.getLocalName())) {
                continue;
            }
            Element relation = (Element) node;
            String id = relation.getAttribute("Id");
            if (!id.isEmpty()) {
                entries.put(id, entries.containsKey(id) ? null : resolve(source, relation));
            }
        }
        return entries;
    }

    /**
     * 限定目标为正文相对位置或包内绝对位置的媒体文件。兼容 URI 转义名和中文原名。
     *
     * @param source DOCX 快照
     * @param relation 主文档的关系元素
     * @return 唯一的内部位图部件，不可用时返回空
     * @author WangYunL
     * @since 2026-12-20
     */
    private static ZipArchiveEntry resolve(ZipSecureFile source, Element relation) {
        String type = relation.getAttribute("Type");
        String mode = relation.getAttribute("TargetMode");
        boolean image = IMAGE.equals(type) || STRICT_IMAGE.equals(type);
        boolean internal = mode.isEmpty() || "Internal".equals(mode);
        if (!image || !internal) {
            return null;
        }
        String target = relation.getAttribute("Target");
        if (target.startsWith(CURRENT_FOLDER)) {
            target = target.substring(CURRENT_FOLDER.length());
        }
        String name = target.startsWith("/") ? target.substring(1) : "word/" + target;
        if (!name.startsWith(MEDIA) || INVALID_PATH.matcher(name).find()) {
            return null;
        }
        try {
            URI uri = URI.create(name.replace(" ", "%20"));
            String decoded = uri.getPath();
            if (INVALID_PATH.matcher(decoded).find() || decoded.indexOf(REPLACEMENT) >= 0) {
                return null;
            }
            String raw = uri.getRawPath();
            String path = source.getEntry(raw) == null ? decoded : raw;
            Iterator<ZipArchiveEntry> matches = source.getEntries(path).iterator();
            ZipArchiveEntry entry = matches.hasNext() ? matches.next() : null;
            if (entry == null || matches.hasNext()) {
                return null;
            }
            boolean regular = !entry.isDirectory() && !entry.isUnixSymlink();
            return regular && source.canReadEntryData(entry) ? entry : null;
        } catch (IllegalArgumentException invalid) {
            // 无法解释的 URI 只在正文原处留下占位，不把目标写入附件。@author WangYunL 2026-12-20
            return null;
        }
    }

    /**
     * 首次实际引用时读取固定长度的文件头，扩展名及格式签名必须同时匹配。
     *
     * @param source DOCX 快照
     * @param entry 经过路径核对的图片部件
     * @return 导出用小写扩展名，非白名单位图或无法读取时返回空
     * @author WangYunL
     * @since 2026-12-20
     */
    static String extension(ZipSecureFile source, ZipArchiveEntry entry) {
        String name = entry.getName().toLowerCase(Locale.ROOT);
        byte[] header = new byte[HEADER_SIZE];
        try (DataInputStream input = new DataInputStream(source.getInputStream(entry))) {
            input.readFully(header);
        } catch (IOException unreadable) {
            // 文件头不完整时不生成悬空的图片链接。@author WangYunL 2026-12-20
            return null;
        }
        String magic = new String(header, StandardCharsets.ISO_8859_1);
        if (name.endsWith(PNG_SUFFIX) && magic.startsWith(PNG_HEADER)) {
            return "png";
        }
        boolean jpeg = name.endsWith(".jpg") || name.endsWith(".jpeg");
        if (jpeg && magic.startsWith(JPEG_HEADER)) {
            return "jpg";
        }
        boolean gif = magic.startsWith("GIF87a") || magic.startsWith("GIF89a");
        if (gif && name.endsWith(GIF_SUFFIX)) {
            return "gif";
        }
        boolean webp = magic.startsWith("RIFF") && magic.endsWith("WEBP");
        return webp && name.endsWith(".webp") ? "webp" : null;
    }
}
