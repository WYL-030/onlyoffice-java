package com.onlyoffice.word.markdown;

import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 以导出的 Markdown 实际引用为准分配图片文件名，同一来源部件只写入一次。
 *
 * @author WangYunL
 * @since 2026-12-20
 */
public final class WordMarkdownMedia {
    private static final int MAX_IMAGES = 160;
    private static final int MAX_ALT = 160;
    private static final int BUFFER_SIZE = 16384;
    private static final long MAX_IMAGE = 25L * 1024 * 1024;
    private static final long MAX_TOTAL = 64L * 1024 * 1024;
    private static final String MISSING = "（图片未导出）";
    private static final String MARKUP = "\\`*_{}()<>#!~&";
    private static final int MAX_ALT_DEPTH = 8;
    private final ZipSecureFile source;
    private final Map<String, ZipArchiveEntry> relationships;
    private final Map<String, Image> images = new LinkedHashMap<>(16);
    private long declaredBytes;

    /**
     * 绑定生成正文时使用的同一快照，图片只在引用时检查文件头。
     *
     * @param source 由导出方管理生命周期的 DOCX 快照
     * @throws IOException 主文档关系表读取失败
     * @author WangYunL
     * @since 2026-12-20
     */
    public WordMarkdownMedia(ZipSecureFile source) throws IOException {
        this.source = source;
        relationships = WordMarkdownImageParts.relationships(source);
    }

    /**
     * 按首次引用顺序生成相对链接。缺失、外部或未通过类型检查的图片使用纯文本占位。
     *
     * @param relationshipId 当前正文图片的关系编号
     * @param alt 本处图片的替代文字，可为空
     * @return 可放入正文或表格的 Markdown 图片标记或占位文字
     * @author WangYunL
     * @since 2026-12-20
     */
    String reference(String relationshipId, String alt) {
        ZipArchiveEntry entry = relationships.get(relationshipId);
        if (entry == null) {
            return MISSING;
        }
        Image image = images.get(entry.getName());
        if (image == null) {
            String extension = WordMarkdownImageParts.extension(source, entry);
            if (extension == null) {
                relationships.remove(relationshipId);
                return MISSING;
            }
            if (images.size() >= MAX_IMAGES) {
                throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Markdown 最多导出 160 个图片部件");
            }
            checkBytes(entry.getSize(), declaredBytes);
            declaredBytes += entry.getSize();
            image = new Image(entry, images.size() + 1, extension);
            images.put(entry.getName(), image);
        }
        String label = description(alt);
        return "![" + (label.isEmpty() ? "图片" + image.number : label) + "](" + image.path + ")";
    }

    /**
     * 按码点限长，移除换行与不可见控制符。竖线留给表格写出器按单元格上下文转义。
     *
     * @param alt 原始替代文字
     * @return 单行且不能闭合图片标记的替代文字
     * @author WangYunL
     * @since 2026-12-20
     */
    private static String description(String alt) {
        if (alt == null) {
            return "";
        }
        StringBuilder label = new StringBuilder();
        int offset = 0;
        for (int index = 0; index < MAX_ALT && offset < alt.length(); index++) {
            int code = alt.codePointAt(offset);
            offset += Character.charCount(code);
            boolean invisible = Character.isISOControl(code) || Character.getType(code) == Character.FORMAT;
            if (invisible || Character.isWhitespace(code)) {
                label.append(' ');
            } else if (MARKUP.indexOf(code) >= 0) {
                label.append("&#").append(code).append(';');
            } else {
                label.appendCodePoint(code);
            }
        }
        String text = label.toString().trim();
        return balanced(text) ? text : text.replace("[", "&#91;").replace("]", "&#93;");
    }

    /**
     * 检查截断后的方括号能否作为普通说明文字保留。未配对时整段转义，避免提前闭合图片。
     *
     * @param text 已限制长度并保护括号、反斜线和标签的替代文字
     * @return 方括号成对且嵌套不超过限制时返回真
     * @author WangYunL
     * @since 2026-12-20
     */
    private static boolean balanced(String text) {
        int depth = 0;
        for (int i = 0; i < text.length(); i++) {
            char value = text.charAt(i);
            if (value == '[') {
                depth++;
            } else if (value == ']') {
                depth--;
            }
            if (depth < 0 || depth > MAX_ALT_DEPTH) {
                return false;
            }
        }
        return depth == 0;
    }

    /**
     * 将已引用图片按注册顺序写入同一个 ZIP，复制原字节并核对实际长度及校验码。
     *
     * @param target 由导出方负责关闭的 ZIP 输出流
     * @throws IOException 图片数据损坏或 ZIP 写入失败
     * @author WangYunL
     * @since 2026-12-20
     */
    public void writeTo(ZipOutputStream target) throws IOException {
        byte[] buffer = new byte[BUFFER_SIZE];
        long total = 0;
        for (Image image : images.values()) {
            target.putNextEntry(new ZipEntry(image.path));
            CRC32 crc = new CRC32();
            long count = 0;
            try (InputStream input = source.getInputStream(image.entry)) {
                int length;
                while ((length = input.read(buffer)) != -1) {
                    count += length;
                    checkBytes(count, total);
                    crc.update(buffer, 0, length);
                    target.write(buffer, 0, length);
                }
            }
            if (count != image.entry.getSize() || crc.getValue() != image.entry.getCrc()) {
                throw new IOException("Word 图片部件的长度或校验值不一致");
            }
            target.closeEntry();
            total += count;
        }
    }

    /**
     * 预检 ZIP 目录长度，并在逐块写出时用同一限额核查实际字节。
     *
     * @param count 当前图片已读取或声明的字节数
     * @param total 此前已计入的图片字节总数
     * @throws ResponseStatusException 超过单图或累计容量限制
     * @author WangYunL
     * @since 2026-12-20
     */
    private static void checkBytes(long count, long total) {
        boolean invalidImage = count < 0 || count > MAX_IMAGE;
        if (invalidImage || count > MAX_TOTAL - total) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Markdown 单张图片最多 25 MiB，图片合计最多 64 MiB");
        }
    }

    /**
     * 正文图片与受控导出名的对应关系。
     *
     * @author WangYunL
     * @since 2026-12-20
     */
    private static final class Image {
        private final ZipArchiveEntry entry;
        private final int number;
        private final String path;

        /**
         * 以首次引用序号构造导出名，不在输出路径中复用来源路径。
         *
         * @param entry 来源图片部件
         * @param number 从 1 开始的图片序号
         * @param extension 已核验的位图扩展名
         * @author WangYunL
         * @since 2026-12-20
         */
        private Image(ZipArchiveEntry entry, int number, String extension) {
            this.entry = entry;
            this.number = number;
            path = "images/image-" + number + "." + extension;
        }
    }
}
