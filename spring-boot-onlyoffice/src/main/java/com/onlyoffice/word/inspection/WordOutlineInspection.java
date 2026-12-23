package com.onlyoffice.word.inspection;

import com.onlyoffice.conversion.ConversionSourceStore;
import com.onlyoffice.document.comparison.ComparisonDocxPackage;
import com.onlyoffice.document.storage.DocumentDigest;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.editor.WordOutlinePreviewEditor;
import com.onlyoffice.word.comparison.MarkedDocxPair;
import com.onlyoffice.word.comparison.WordContentControlPart;
import com.onlyoffice.word.comparison.WordStructureDiff;
import com.onlyoffice.word.markdown.WordMarkdownExport;
import com.onlyoffice.word.xml.WordCommentAnchors;
import com.onlyoffice.word.xml.WordCommentDefinitions;
import com.onlyoffice.word.xml.WordComparisonPartPaths;
import com.onlyoffice.word.xml.WordComparisonScope;
import com.onlyoffice.word.xml.WordFieldInstruction;
import com.onlyoffice.word.xml.WordFieldPart;
import com.onlyoffice.word.xml.WordFormattingStyles;
import com.onlyoffice.word.xml.WordInspectionXml;
import com.onlyoffice.word.xml.WordMarkPart;
import com.onlyoffice.word.xml.WordNavigationBookmarks;
import com.onlyoffice.word.xml.WordOutlineHeadings;
import com.onlyoffice.word.xml.WordSectionStories;

import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.w3c.dom.Document;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Semaphore;
import java.util.regex.Pattern;

import static com.onlyoffice.word.xml.WordInspectionXml.body;
import static com.onlyoffice.word.xml.WordInspectionXml.xml;

/** 检查正文标题并生成按检查版本绑定的书签副本。@author WangYunL */
@Service
public class WordOutlineInspection {
    private static final int MAX_COMMENT_ID_LENGTH = 64;
    private static final int MAX_INVENTORY_PARTS = 128;
    private static final long MAX_INVENTORY_XML = 24L * 1024 * 1024;
    private static final Pattern REVISION = Pattern.compile("[0-9a-f]{64}");
    private final ConversionSourceStore sources;
    private final WordOutlinePreviewEditor viewer;
    private final Semaphore fontInspection = new Semaphore(1);

    WordOutlineInspection(ConversionSourceStore sources, WordOutlinePreviewEditor viewer) {
        this.sources = sources;
        this.viewer = viewer;
    }

    Result inspect(LocalDocumentStore.Document file) throws IOException {
        try (ConversionSourceStore.Source snapshot = sources.registerDocument(file)) {
            ComparisonDocxPackage.requireSource(snapshot.path);
            try (ZipSecureFile zip = new ZipSecureFile(snapshot.path.toFile())) {
                Outline outline = read(zip);
                return new Result(entries(outline.headings), DocumentDigest.sha256(snapshot.path));
            } catch (IOException failure) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "无法读取 Word 大纲，请检查正文和样式部件");
            }
        }
    }

    /** 标题编号只在对应文件字节版本内有效。@author WangYunL */
    Map<String, Object> locate(LocalDocumentStore.Document file, String revision, int number) throws IOException {
        validateSelection(revision, number);
        return preview(file, revision, zip -> {
            Outline outline = read(zip);
            WordOutlineHeadings.Heading heading = outline.heading(number);
            return new PreviewAnchor(outline.body, heading.paragraph, -1);
        });
    }

    /** 独立批注检查与大纲使用同一份原稿版本。@author WangYunL */
    List<WordCommentInventory.ThreadEntry> comments(LocalDocumentStore.Document file, String revision) throws IOException {
        validateRevision(revision);
        try (ConversionSourceStore.Source snapshot = sources.registerDocument(file)) {
            requireRevision(snapshot, revision);
            return readComments(snapshot, false);
        }
    }

    /** 批量汇总直接冻结已保存版本，保留完整批注正文与回复。@author WangYunL */
    List<WordCommentInventory.ThreadEntry> fullComments(LocalDocumentStore.Document file) throws IOException {
        try (ConversionSourceStore.Source snapshot = sources.registerDocument(file)) {
            return readComments(snapshot, true);
        }
    }

    private static List<WordCommentInventory.ThreadEntry> readComments(ConversionSourceStore.Source snapshot, boolean full) throws IOException {
        ComparisonDocxPackage.requireSource(snapshot.path);
        try (ZipSecureFile zip = new ZipSecureFile(snapshot.path.toFile())) {
            return WordCommentInventory.read(new WordMarkPart(body(zip)), commentDefinitions(zip), full);
        } catch (IOException failure) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "无法读取 Word 批注");
        }
    }

    /** 仅对拥有正文锚点的根批注建立临时定位书签。@author WangYunL */
    Map<String, Object> locateComment(LocalDocumentStore.Document file, String revision, String id) throws IOException {
        validateRevision(revision);
        if (id.isEmpty() || id.length() > MAX_COMMENT_ID_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "批注编号无效");
        }
        return preview(file, revision, zip -> {
            WordMarkPart part = new WordMarkPart(body(zip));
            WordCommentAnchors.Range range = part.commentAnchors().entries().get(id);
            if (range == null || commentDefinitions(zip).discussion(id) == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "当前正文中没有可定位的此批注");
            }
            WordCommentAnchors.Point point = range.start();
            return new PreviewAnchor(part, point.paragraph, point.offset);
        });
    }

    private static WordCommentDefinitions commentDefinitions(ZipSecureFile zip) throws IOException {
        Document relationships = xml(zip, WordSectionStories.RELS);
        Document comments = xml(zip, WordComparisonPartPaths.relatedPart(relationships, "comments"));
        if (comments == null) {
            return new WordCommentDefinitions(null, null, null);
        }
        return new WordCommentDefinitions(comments,
            xml(zip, WordComparisonPartPaths.relatedPart(relationships, "commentsExtended")),
            xml(zip, WordComparisonPartPaths.relatedPart(relationships, "commentsIds")));
    }

    private Map<String, Object> preview(LocalDocumentStore.Document file, String revision, AnchorReader reader) throws IOException {
        Path copy = sources.createComparisonFile();
        try (ConversionSourceStore.Source snapshot = sources.registerDocument(file)) {
            requireRevision(snapshot, revision);
            ComparisonDocxPackage.requireSource(snapshot.path);
            String bookmark;
            try (ZipSecureFile zip = new ZipSecureFile(snapshot.path.toFile())) {
                PreviewAnchor anchor = reader.read(zip);
                bookmark = new WordNavigationBookmarks(anchor.body, "OfficeOutline").at(anchor.paragraph, anchor.offset);
                WordOutlinePreviewCopy.write(zip, anchor.body.document(), copy);
            }
            Map<String, Object> result = viewer.open(file, copy);
            result.put("bookmark", bookmark);
            return result;
        } finally {
            sources.removeFile(copy);
        }
    }

    /** 书签列表与大纲来自相同文件版本，只读取正文部件。@author WangYunL */
    List<WordSavedBookmarks.Entry> bookmarks(LocalDocumentStore.Document file, String revision) throws IOException {
        validateRevision(revision);
        try (ConversionSourceStore.Source snapshot = sources.registerDocument(file)) {
            requireRevision(snapshot, revision);
            return bookmarks(snapshot);
        }
    }

    /** 正文和实际引用的侧部件分别使用自己的 OPC 关系，不访问外部地址。@author WangYunL */
    List<WordLinkInventory.Link> links(LocalDocumentStore.Document file, String revision) throws IOException {
        validateRevision(revision);
        try (ConversionSourceStore.Source snapshot = sources.registerDocument(file)) {
            requireRevision(snapshot, revision);
            ComparisonDocxPackage.requireSource(snapshot.path);
            try (ZipSecureFile zip = new ZipSecureFile(snapshot.path.toFile())) {
                Document main = body(zip);
                Document relations = xml(zip, WordSectionStories.RELS);
                WordLinkInventory inventory = new WordLinkInventory(main);
                inventory.append(new WordMarkPart(main), WordComparisonScope.BODY, relations);
                appendInventoryStories(zip, main, relations, true, (name, part, scope, links) -> inventory.append(part, scope, links));
                return inventory.entries;
            } catch (IOException failure) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "无法读取 Word 超链接");
            }
        }
    }

    /** 检查保存的域指令与标志，正文和实际引用的页眉页脚均纳入清单。@author WangYunL */
    List<WordFieldInventory.Entry> fields(LocalDocumentStore.Document file, String revision) throws IOException {
        validateRevision(revision);
        try (ConversionSourceStore.Source snapshot = sources.registerDocument(file)) {
            requireRevision(snapshot, revision);
            ComparisonDocxPackage.requireSource(snapshot.path);
            try (ZipSecureFile zip = new ZipSecureFile(snapshot.path.toFile())) {
                Document main = body(zip);
                WordFieldInventory inventory = new WordFieldInventory();
                inventory.append(new WordMarkPart(main), WordComparisonScope.BODY);
                appendInventoryStories(zip, main, xml(zip, WordSectionStories.RELS), false,
                    (name, part, scope, ignored) -> inventory.append(part, scope));
                return inventory.entries;
            } catch (IOException failure) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "无法读取 Word 域");
            }
        }
    }

    /** 检查当前文件的图片说明与装饰标记，复用已保存部件的范围。@author WangYunL */
    WordPictureInventory pictures(LocalDocumentStore.Document file, String revision) throws IOException {
        validateRevision(revision);
        try (ConversionSourceStore.Source snapshot = sources.registerDocument(file)) {
            requireRevision(snapshot, revision);
            ComparisonDocxPackage.requireSource(snapshot.path);
            try (ZipSecureFile zip = new ZipSecureFile(snapshot.path.toFile())) {
                return readPictures(zip);
            } catch (IOException failure) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "无法读取 Word 图片说明");
            }
        }
    }

    /** 检查、写入申请都用同一部件顺序生成图片编号。@author WangYunL */
    public static WordPictureInventory readPictures(ZipSecureFile zip) throws IOException {
        Document main = body(zip);
        WordPictureInventory inventory = new WordPictureInventory();
        inventory.append(new WordMarkPart(main), WordComparisonScope.BODY, WordComparisonScope.BODY_PART);
        appendInventoryStories(zip, main, xml(zip, WordSectionStories.RELS), false,
            (name, part, scope, ignored) -> inventory.append(part, scope, name));
        return inventory;
    }

    /** 从授权快照读取字体声明，无需转换预览或查询操作系统字体。@author WangYunL */
    List<WordFontInventory.Entry> fonts(LocalDocumentStore.Document file) throws IOException {
        if (!fontInspection.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "已有 Word 文档正在检查字体");
        }
        try (ConversionSourceStore.Source snapshot = sources.registerDocument(file)) {
            ComparisonDocxPackage.requireSource(snapshot.path);
            try (ZipSecureFile zip = new ZipSecureFile(snapshot.path.toFile())) {
                WordFontInventory inventory = new WordFontInventory();
                Document main = body(zip);
                Document relations = xml(zip, WordSectionStories.RELS);
                visitFontContent(zip, main, relations, (name, story, source) -> inventory.append(story, source));
                appendFontPart(zip, relations, inventory, "numbering", WordFontInventory.Source.NUMBERING);
                appendFontPart(zip, relations, inventory, "fontTable", WordFontInventory.Source.FONT_TABLE);
                appendFontPart(zip, relations, inventory, "theme", WordFontInventory.Source.THEME);
                return inventory.entries();
            }
        } finally {
            fontInspection.release();
        }
    }

    /** 检查与另存副本共享正文、实际引用的故事部件和样式来源。@author WangYunL */
    public static void visitFontContent(ZipSecureFile zip, Document main, Document relations, FontContentReader reader) throws IOException {
        reader.accept(WordComparisonScope.BODY_PART, main, WordFontInventory.Source.BODY);
        appendInventoryStories(zip, main, relations, false, (name, part, scope, ignored) -> {
            Document story = part.document();
            String element = WordMarkPart.wordName(story.getDocumentElement());
            boolean margin = "hdr".equals(element) || "ftr".equals(element);
            reader.accept(name, story, margin ? WordFontInventory.Source.HEADER_FOOTER : WordFontInventory.Source.NOTES);
        });
        String styles = WordComparisonPartPaths.relatedPart(relations, "styles");
        Document stylePart = xml(zip, styles);
        if (stylePart != null) {
            reader.accept(styles, stylePart, WordFontInventory.Source.STYLES);
        }
    }

    /** 处理一个实际读取的字体来源。@author WangYunL */
    @FunctionalInterface
    public interface FontContentReader {
        /**
         * 收集当前部件的字体配置。
         * @param name 原稿内部路径
         * @param part 已读 XML
         * @param source 部件分类
         */
        void accept(String name, Document part, WordFontInventory.Source source);
    }

    private static void appendFontPart(ZipSecureFile zip, Document relationships, WordFontInventory inventory, String type,
                                       WordFontInventory.Source source) throws IOException {
        String path = WordComparisonPartPaths.relatedPart(relationships, type);
        inventory.append(xml(zip, path), source);
    }

    /** 图片编号在同一版正文中重建，定位到图片所在的实际段落。@author WangYunL */
    Map<String, Object> locatePicture(LocalDocumentStore.Document file, String revision, int number) throws IOException {
        validateSelection(revision, number);
        return preview(file, revision, zip -> {
            WordMarkPart part = new WordMarkPart(body(zip));
            WordPictureInventory inventory = new WordPictureInventory();
            inventory.append(part, WordComparisonScope.BODY, WordComparisonScope.BODY_PART);
            if (number > inventory.entries.size()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择可定位的正文图片");
            }
            return new PreviewAnchor(part, inventory.entries.get(number - 1).paragraph - 1, -1);
        });
    }

    /** 各清单使用实际节引用及统一读取上限，只有链接检查需要侧部件关系。@author WangYunL */
    private static void appendInventoryStories(ZipSecureFile zip, Document body, Document relations,
                                               boolean includeRelations, InventoryReader append) throws IOException {
        Set<String> parts = new LinkedHashSet<>(WordSectionStories.slots(body, relations).values());
        String footnotes = WordComparisonPartPaths.relatedPart(relations, "footnotes");
        String endnotes = WordComparisonPartPaths.relatedPart(relations, "endnotes");
        parts.add(footnotes);
        parts.add(endnotes);
        parts.remove(null);
        parts.remove(WordComparisonScope.BODY_PART);
        long bytes = zip.getEntry(WordComparisonScope.BODY_PART).getSize();
        if (includeRelations) {
            bytes += entrySize(zip, WordSectionStories.RELS);
        }
        if (parts.size() > MAX_INVENTORY_PARTS) {
            throw MarkedDocxPair.tooLarge();
        }
        for (String name : parts) {
            ZipArchiveEntry entry = zip.getEntry(name);
            if (entry != null) {
                String relationPath = includeRelations ? WordStructureDiff.relationshipsPath(name) : null;
                bytes += entry.getSize() + entrySize(zip, relationPath);
                if (bytes > MAX_INVENTORY_XML) {
                    throw MarkedDocxPair.tooLarge();
                }
                WordComparisonScope scope = name.equals(footnotes) ? WordComparisonScope.FOOTNOTE
                    : name.equals(endnotes) ? WordComparisonScope.ENDNOTE : WordComparisonScope.part(name);
                append.accept(name, new WordMarkPart(xml(zip, name)), scope, xml(zip, relationPath));
            }
        }
    }

    private static long entrySize(ZipSecureFile zip, String name) {
        ZipArchiveEntry entry = name == null ? null : zip.getEntry(name);
        return entry == null ? 0 : entry.getSize();
    }

    /** 回调接收已读部件及对应的可选关系文档。@author WangYunL */
    @FunctionalInterface
    private interface InventoryReader {
        /**
         * 收集实际引用的文档部件。
         *
         * @param name 原稿的包内部件路径
         * @param part 文档部件
         * @param scope 文档位置
         * @param relations 该部件的可选关系
         */
        void accept(String name, WordMarkPart part, WordComparisonScope scope, Document relations);
    }

    /** 正文域编号固定在清单前段，只允许建立正文定位书签。@author WangYunL */
    Map<String, Object> locateField(LocalDocumentStore.Document file, String revision, int number) throws IOException {
        validateSelection(revision, number);
        return preview(file, revision, zip -> {
            WordMarkPart part = new WordMarkPart(body(zip));
            List<WordFieldInstruction> fields = WordFieldPart.read(part);
            if (number > fields.size()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择有正文位置的域");
            }
            WordFieldInstruction field = fields.get(number - 1);
            return new PreviewAnchor(part, field.paragraph, field.offset);
        });
    }

    /** 只检查已保存的控件配置，不读取或执行绑定的 XPath。@author WangYunL */
    List<WordControlInventory.Entry> controls(LocalDocumentStore.Document file, String revision) throws IOException {
        validateRevision(revision);
        try (ConversionSourceStore.Source snapshot = sources.registerDocument(file)) {
            requireRevision(snapshot, revision);
            ComparisonDocxPackage.requireSource(snapshot.path);
            try (ZipSecureFile zip = new ZipSecureFile(snapshot.path.toFile())) {
                Document main = body(zip);
                WordControlInventory inventory = new WordControlInventory();
                inventory.append(new WordMarkPart(main), WordComparisonScope.BODY);
                appendInventoryStories(zip, main, xml(zip, WordSectionStories.RELS), false,
                    (name, part, scope, ignored) -> inventory.append(part, scope));
                return inventory.entries;
            } catch (IOException failure) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "无法读取 Word 内容控件");
            }
        }
    }

    /** 定位序号对照同一版本的正文控件，侧部件和没有实际段落的控件仅供检查。@author WangYunL */
    Map<String, Object> locateControl(LocalDocumentStore.Document file, String revision, int number) throws IOException {
        validateSelection(revision, number);
        return preview(file, revision, zip -> {
            WordMarkPart part = new WordMarkPart(body(zip));
            List<WordContentControlPart.Control> controls = WordContentControlPart.read(part);
            if (number > controls.size() || !WordControlInventory.hasPosition(controls.get(number - 1))) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择有正文位置的内容控件");
            }
            return new PreviewAnchor(part, controls.get(number - 1).paragraph(), -1);
        });
    }

    /** 对原有书签直接开启只读源快照，省去临时书签写入。@author WangYunL */
    Map<String, Object> locateBookmark(LocalDocumentStore.Document file, String revision, String name) throws IOException {
        validateRevision(revision);
        if (!WordSavedBookmarks.validName(name)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "书签名称无效");
        }
        try (ConversionSourceStore.Source snapshot = sources.registerDocument(file)) {
            requireRevision(snapshot, revision);
            if (bookmarks(snapshot).stream().noneMatch(entry -> entry.name.equals(name))) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "当前文档中没有可唯一定位的此书签");
            }
            Map<String, Object> result = viewer.open(file, snapshot.path);
            result.put("bookmark", name);
            return result;
        }
    }

    private static List<WordSavedBookmarks.Entry> bookmarks(ConversionSourceStore.Source snapshot) throws IOException {
        ComparisonDocxPackage.requireSource(snapshot.path);
        try (ZipSecureFile zip = new ZipSecureFile(snapshot.path.toFile())) {
            return WordSavedBookmarks.list(body(zip));
        } catch (IOException failure) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "无法读取 Word 书签");
        }
    }

    /** 在同一保存版本内计算正文统计，并复用大纲的标题边界。@author WangYunL */
    WordTextStatistics statistics(LocalDocumentStore.Document file, String revision) throws IOException {
        validateRevision(revision);
        try (ConversionSourceStore.Source snapshot = sources.registerDocument(file)) {
            requireRevision(snapshot, revision);
            ComparisonDocxPackage.requireSource(snapshot.path);
            try (ZipSecureFile zip = new ZipSecureFile(snapshot.path.toFile())) {
                Outline outline = read(zip);
                return WordTextStatistics.read(outline.text, outline.headings);
            }
        }
    }

    /** 从选定标题开始摘录，默认包含下一同级或更高级标题前的子章节。@author WangYunL */
    byte[] sectionText(LocalDocumentStore.Document file, String revision, int number, boolean includeSubsections,
                       WordOutlineExportFormat format) throws IOException {
        validateSelection(revision, number);
        try (ConversionSourceStore.Source snapshot = sources.registerDocument(file)) {
            requireRevision(snapshot, revision);
            ComparisonDocxPackage.requireSource(snapshot.path);
            try (ZipSecureFile zip = new ZipSecureFile(snapshot.path.toFile())) {
                Outline outline = read(zip);
                int[] boundaries = includeSubsections ? WordOutlineHeadings.chapterEnds(outline.headings) : null;
                return outline.render(number, boundaries, format == WordOutlineExportFormat.MARKDOWN ? outline.markdown(zip) : null);
            }
        }
    }

    /** 同一次版本检查和正文扫描用于所有选中章节。@author WangYunL */
    public void sectionArchive(LocalDocumentStore.Document file, WordOutlineSectionArchive archive, Path target) throws IOException {
        validateRevision(archive.revision);
        try (ConversionSourceStore.Source snapshot = sources.registerDocument(file)) {
            requireRevision(snapshot, archive.revision);
            ComparisonDocxPackage.requireSource(snapshot.path);
            try (ZipSecureFile zip = new ZipSecureFile(snapshot.path.toFile())) {
                archive.write(read(zip), zip, target);
            }
        }
    }

    private static void validateSelection(String revision, int number) {
        validateRevision(revision);
        if (number < 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请先检查大纲并选定标题");
        }
    }

    /** 多个大纲入口共用同一摘要校验。@author WangYunL */
    public static void validateRevision(String revision) {
        if (!REVISION.matcher(revision).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请重新读取 Word 大纲");
        }
    }

    public static void requireRevision(ConversionSourceStore.Source snapshot, String revision) throws IOException {
        if (!revision.equals(DocumentDigest.sha256(snapshot.path))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "文档已保存新版本，请重新读取大纲");
        }
    }

    private static Outline read(ZipSecureFile zip) throws IOException {
        WordMarkPart part = new WordMarkPart(body(zip));
        WordFormattingStyles styles = WordInspectionXml.styles(zip);
        List<String> text = part.texts();
        return new Outline(part, text, WordOutlineHeadings.read(part, text, styles), styles);
    }

    private static List<Entry> entries(List<WordOutlineHeadings.Heading> headings) {
        List<Entry> output = new ArrayList<>(headings.size());
        WordOutlineDuplicateTitles.Group[] duplicates = WordOutlineDuplicateTitles.find(headings);
        int previous = 0;
        for (int index = 0; index < headings.size(); index++) {
            WordOutlineHeadings.Heading heading = headings.get(index);
            output.add(new Entry(index + 1, heading, heading.level > previous + 1, duplicates[index]));
            previous = heading.level;
        }
        return output;
    }

    /** 从已验证的原稿读取可定位的文字位置。@author WangYunL */
    @FunctionalInterface
    private interface AnchorReader {
        /**
         * 读取定位目标。
         *
         * @param source 已核验的 DOCX
         * @return 定位坐标
         * @throws IOException 读取部件失败
         * @author WangYunL
         */
        PreviewAnchor read(ZipSecureFile source) throws IOException;
    }

    /** 保存待写入书签的正文和可见文本坐标。@author WangYunL */
    private static final class PreviewAnchor {
        final WordMarkPart body;
        final int paragraph;
        final int offset;

        PreviewAnchor(WordMarkPart body, int paragraph, int offset) {
            this.body = body;
            this.paragraph = paragraph;
            this.offset = offset;
        }
    }

    /** 只返回标题摘要及层级，保留源码的正文顺序。@author WangYunL */
    static final class Entry {
        public final int number;
        public final int level;
        public final String title;
        public final boolean levelGap;
        public final int duplicateFirst;
        public final int duplicateCount;

        Entry(int number, WordOutlineHeadings.Heading heading, boolean levelGap, WordOutlineDuplicateTitles.Group duplicates) {
            this.number = number;
            this.level = heading.level;
            this.title = WordOutlineHeadings.label(heading.title);
            this.levelGap = levelGap;
            duplicateFirst = duplicates.count > 1 ? duplicates.first : 0;
            duplicateCount = duplicates.count > 1 ? duplicates.count : 0;
        }
    }

    /** 对外沿用大纲列表结构，快照版本通过响应头传递。@author WangYunL */
    static final class Result {
        final List<Entry> entries;
        final String revision;

        Result(List<Entry> entries, String revision) {
            this.entries = entries;
            this.revision = revision;
        }
    }

    /** 段落坐标和对应的正文树保持在同一次读取中。@author WangYunL */
    static final class Outline {
        final WordMarkPart body;
        final List<String> text;
        final List<WordOutlineHeadings.Heading> headings;
        final WordFormattingStyles styles;

        Outline(WordMarkPart body, List<String> text, List<WordOutlineHeadings.Heading> headings, WordFormattingStyles styles) {
            this.body = body;
            this.text = text;
            this.headings = headings;
            this.styles = styles;
        }

        WordOutlineHeadings.Heading heading(int number) {
            if (number > headings.size()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "标题序号超出当前大纲");
            }
            return headings.get(number - 1);
        }

        /** 单章和归档采用完全相同的段落边界、BOM 及换行。@author WangYunL */
        WordMarkdownExport.Sections markdown(ZipSecureFile zip) throws IOException {
            return WordMarkdownExport.sections(zip, body, styles, text);
        }

        /** 两种输出使用同一标题坐标，边界与原有 TXT 保持一致。@author WangYunL */
        byte[] render(int number, int[] boundaries, WordMarkdownExport.Sections markdown) {
            WordOutlineHeadings.Heading start = heading(number);
            int boundary = boundaries == null ? number : boundaries[number - 1];
            int end = boundary < headings.size() ? headings.get(boundary).paragraph : text.size();
            if (markdown != null) {
                return markdown.render(start.paragraph, end);
            }
            String content = String.join("\n", text.subList(start.paragraph, end))
                .replace("\r\n", "\n").replace('\r', '\n').replace("\n", "\r\n");
            return ("\uFEFF" + content + "\r\n").getBytes(StandardCharsets.UTF_8);
        }
    }
}
