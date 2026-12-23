package com.onlyoffice.word.comparison;

import com.onlyoffice.word.xml.WordCommentDefinitions;
import com.onlyoffice.word.xml.WordComparisonPartPaths;
import com.onlyoffice.word.xml.WordComparisonScope;
import com.onlyoffice.word.xml.WordFieldInstruction;
import com.onlyoffice.word.xml.WordFieldPart;
import com.onlyoffice.word.xml.WordFormattingStyles;
import com.onlyoffice.word.xml.WordMarkPart;
import com.onlyoffice.word.xml.WordNumberingDefinitions;
import com.onlyoffice.word.xml.WordSectionStories;

import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream;
import org.apache.commons.compress.archivers.zip.ZipFile;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.w3c.dom.Document;
import org.xml.sax.SAXException;

import java.io.ByteArrayInputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Pattern;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;

/** 从两份原始快照分别生成带颜色标记的只读副本，保留各自的样式、媒体和关系。@author WangYunL */
public final class MarkedDocxPair {
    private static final String BODY = WordComparisonScope.BODY_PART;
    private static final Pattern STORY = Pattern.compile("word/(?:header[0-9]+|footer[0-9]+|footnotes|endnotes)\\.xml");
    private static final int MAX_PART_BYTES = 8 * 1024 * 1024;
    private static final int MAX_TOTAL_XML_BYTES = 24 * 1024 * 1024;
    private static final int MAX_STORIES = 128;
    private static final int MAX_ENTRIES = 10000;

    private MarkedDocxPair() {
    }

    /** 在临时双栏副本里标记文字及格式差异，输出独立于原稿。@author WangYunL */
    public static ComparisonNavigation write(Path original, Path revised, Path originalOutput, Path revisedOutput) throws IOException {
        ComparisonNavigation navigation = new ComparisonNavigation();
        requireSeparateOutput(originalOutput, original);
        requireSeparateOutput(originalOutput, revised);
        requireSeparateOutput(revisedOutput, original);
        requireSeparateOutput(revisedOutput, revised);
        requireSeparateOutput(originalOutput, revisedOutput);
        try (Source left = new Source(original, originalOutput); Source right = new Source(revised, revisedOutput)) {
            Set<String> stories = new TreeSet<>();
            left.collectStories(stories);
            right.collectStories(stories);
            WordMarkPart originalBody = left.read(BODY);
            WordMarkPart revisedBody = right.read(BODY);
            Document oldRelations = left.readXml(WordSectionStories.RELS);
            Document newRelations = right.readXml(WordSectionStories.RELS);
            Map<String, String> oldSlots = WordSectionStories.slots(originalBody.document(), oldRelations);
            Map<String, String> newSlots = WordSectionStories.slots(revisedBody.document(), newRelations);
            left.slots = oldSlots;
            right.slots = newSlots;
            left.styles = new WordFormattingStyles(left.readXml("word/styles.xml"));
            right.styles = new WordFormattingStyles(right.readXml("word/styles.xml"));
            left.readNumberingAndComments(oldRelations);
            right.readNumberingAndComments(newRelations);
            markParts(left, BODY, originalBody, right, BODY, revisedBody, navigation);
            for (WordSectionStories.Pair pair : WordSectionStories.pairs(oldSlots, newSlots)) {
                markParts(left, pair.original, left.read(pair.original), right, pair.revised, right.read(pair.revised), navigation);
            }
            for (String story : stories) {
                if (story.endsWith("notes.xml")) {
                    markParts(left, story, left.read(story), right, story, right.read(story), navigation);
                }
            }
            navigation.appendFieldChanges();
            navigation.appendControlChanges();
        navigation.annotateRepeatedTextChanges();
            left.finish();
            right.finish();
        }
        return navigation;
    }

    /** 在写回字体标记之前读取结构，在文字游程拆分之后加入真实可寻址书签。@author WangYunL */
    private static void markParts(Source left, String oldName, WordMarkPart oldPart, Source right,
                                  String newName, WordMarkPart newPart, ComparisonNavigation navigation) throws IOException {
        Document oldRelationships = left.readXml(WordStructureDiff.relationshipsPath(oldName));
        Document newRelationships = right.readXml(WordStructureDiff.relationshipsPath(newName));
        WordStructureDiff.Part oldStructure = left.structure(oldName, oldPart, oldRelationships);
        WordStructureDiff.Part newStructure = right.structure(newName, newPart, newRelationships);
        InPlaceTextDiff.Result result = InPlaceTextDiff.compare(oldPart.texts(), newPart.texts(),
            oldPart.groups(), newPart.groups());
        String name = oldName != null ? oldName : newName;
        WordComparisonScope scope = WordComparisonScope.part(name);
        String namespace = "OOcmp" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        WordHyperlinkComparison links = new WordHyperlinkComparison(new WordHyperlinkPart(oldPart, oldRelationships),
            new WordHyperlinkPart(newPart, newRelationships));
        WordNavigationStory index = new WordNavigationStory(scope, oldPart, newPart, result, namespace, left.styles, right.styles, links);
        // 游程着色会拆分 DOM，先从原始位置收集域的语义和坐标。@author WangYunL
        List<WordFieldInstruction> originalFields = WordFieldPart.read(oldPart);
        List<WordFieldInstruction> revisedFields = WordFieldPart.read(newPart);
        List<WordContentControlPart.Control> originalControls = WordContentControlPart.read(oldPart);
        List<WordContentControlPart.Control> revisedControls = WordContentControlPart.read(newPart);
        boolean oldMarked = oldPart.apply(result.original, index.formattingMarks(true), true);
        boolean newMarked = newPart.apply(result.revised, index.formattingMarks(false), false);
        index.collectStructures(WordStructureDiff.compare(oldStructure, newStructure, index.correspondence()));
        // 文字仍沿用原差异条目，附加其所在表格，不另计一条结构变化。@author WangYunL
        index.collectTableText(oldStructure, newStructure);
        String oldFallback = null;
        String newFallback = null;
        if (BODY.equals(name)) {
            left.recordSections(oldPart, index, true);
            right.recordSections(newPart, index, false);
        } else {
            int oldSection = left.sectionOf(oldName);
            int newSection = right.sectionOf(newName);
            oldFallback = left.bodyFallback(oldSection < 0 ? newSection : oldSection);
            newFallback = right.bodyFallback(newSection < 0 ? oldSection : newSection);
        }
        index.publish(navigation, oldFallback, newFallback);
        if (BODY.equals(name)) {
            WordPageLayoutComparison.publish(oldPart, newPart, index, navigation);
        }
        index.publishLinks(navigation, oldFallback, newFallback);
        index.publishNumbering(navigation, left.numbering, right.numbering, oldFallback, newFallback);
        index.publishComments(navigation, left.comments, right.comments, oldFallback, newFallback);
        if (BODY.equals(name)) {
            boolean useIds = WordParagraphMoves.sharesParagraphIds(left.optionalSettings(oldRelationships), right.optionalSettings(newRelationships));
            index.publishMoves(navigation, useIds);
            index.publishOutline(navigation, left.styles, right.styles);
        }
        index.publishFields(navigation, originalFields, revisedFields, oldFallback, newFallback);
        index.publishControls(navigation, originalControls, revisedControls, oldFallback, newFallback);
        left.save(oldName, oldPart, oldMarked || index.changed(true));
        right.save(newName, newPart, newMarked || index.changed(false));
    }

    private static void requireSeparateOutput(Path first, Path second) throws IOException {
        boolean samePath = first.toAbsolutePath().normalize().equals(second.toAbsolutePath().normalize());
        boolean bothExisting = Files.exists(first) && Files.exists(second);
        boolean alias = bothExisting && Files.isSameFile(first, second);
        if (samePath || alias) {
            throw new IOException("标记副本必须使用独立的临时文件");
        }
    }

    public static ResponseStatusException tooLarge() {
        return new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "文档超出原位标记的处理上限，可使用原文并排查看");
    }

    /** 私有临时副本只重写发生变化的 XML，图片等其他条目直接复制压缩数据。@author WangYunL */
    private static final class Source implements Closeable {
        private final Path source;
        private final Path target;
        private final ZipFile input;
        private final WordStructureDiff.Reader structureReader;
        Map<String, String> slots = Collections.emptyMap();
        WordFormattingStyles styles;
        WordNumberingDefinitions numbering;
        WordCommentDefinitions comments;
        final List<String> sectionBookmarks = new ArrayList<>();
        private final Set<String> replaced = new HashSet<>();
        private ZipArchiveOutputStream output;

        Source(Path source, Path target) throws IOException {
            this.source = source;
            this.target = target;
            input = new ZipFile(source.toFile());
            structureReader = new WordStructureDiff.Reader(input);
        }

        void collectStories(Set<String> stories) throws IOException {
            Set<String> names = new HashSet<>();
            long totalXml = 0;
            Enumeration<ZipArchiveEntry> entries = input.getEntries();
            while (entries.hasMoreElements()) {
                ZipArchiveEntry entry = entries.nextElement();
                String name = entry.getName();
                if (!names.add(name)) {
                    throw new IOException("Word 包中存在同名部件");
                }
                if (names.size() > MAX_ENTRIES) {
                    throw tooLarge();
                }
                if (BODY.equals(name) || STORY.matcher(name).matches()) {
                    stories.add(name);
                    totalXml += entry.getSize();
                    if (entry.getSize() > MAX_PART_BYTES || totalXml > MAX_TOTAL_XML_BYTES || stories.size() > MAX_STORIES) {
                        throw tooLarge();
                    }
                }
            }
            if (!names.contains(BODY)) {
                throw new IOException("Word 包缺少正文部件");
            }
        }

        WordMarkPart read(String name) throws IOException {
            return new WordMarkPart(readXml(name));
        }

        /** 设置损坏或缺失时放弃来源标识，仍可用唯一正文内容核对顺序。@author WangYunL */
        Document optionalSettings(Document relationships) {
            try {
                return readXml(WordComparisonPartPaths.relatedPart(relationships, "settings"));
            } catch (IOException ignored) {
                return null;
            }
        }

        /** 每侧只从自己的关系表读取一次编号和批注部件，继承既有包内 XML 边界。@author WangYunL */
        void readNumberingAndComments(Document relationships) throws IOException {
            numbering = new WordNumberingDefinitions(readXml(WordComparisonPartPaths.relatedPart(relationships, "numbering")), styles);
            Document content = readXml(WordComparisonPartPaths.relatedPart(relationships, "comments"));
            Document extended = content == null ? null : readXml(WordComparisonPartPaths.relatedPart(relationships, "commentsExtended"));
            Document identifiers = content == null ? null : readXml(WordComparisonPartPaths.relatedPart(relationships, "commentsIds"));
            comments = new WordCommentDefinitions(content, extended, identifiers);
        }

        Document readXml(String name) throws IOException {
            ZipArchiveEntry entry = name == null ? null : input.getEntry(name);
            if (entry == null) {
                return null;
            }
            long size = entry.getSize();
            if (size <= 0 || size > MAX_PART_BYTES) {
                throw new IOException("Word 正文部件大小异常");
            }
            byte[] xml = new byte[(int) size];
            try (DataInputStream stream = new DataInputStream(input.getInputStream(entry))) {
                stream.readFully(xml);
                if (stream.read() != -1) {
                    throw new IOException("Word 部件长度与目录不一致");
                }
            }
            return parse(xml);
        }

        WordStructureDiff.Part structure(String name, WordMarkPart part, Document relationships) throws IOException {
            return structureReader.read(name, part.document(), relationships);
        }

        void recordSections(WordMarkPart body, WordNavigationStory navigation, boolean original) {
            for (int paragraph : body.sectionStarts()) {
                sectionBookmarks.add(navigation.sectionBookmark(paragraph, original));
            }
        }

        int sectionOf(String name) {
            for (Map.Entry<String, String> slot : slots.entrySet()) {
                if (slot.getValue().equals(name)) {
                    return Integer.parseInt(slot.getKey().substring(0, slot.getKey().indexOf(':')));
                }
            }
            return -1;
        }

        String bodyFallback(int index) {
            if (sectionBookmarks.isEmpty()) {
                return null;
            }
            return sectionBookmarks.get(Math.max(0, Math.min(index, sectionBookmarks.size() - 1)));
        }

        void save(String name, WordMarkPart part, boolean changed) throws IOException {
            if (!changed) {
                return;
            }
            if (output == null) {
                output = new ZipArchiveOutputStream(target.toFile());
            }
            ZipArchiveEntry entry = new ZipArchiveEntry(name);
            entry.setTime(input.getEntry(name).getTime());
            output.putArchiveEntry(entry);
            writeXml(part.document(), output);
            output.closeArchiveEntry();
            replaced.add(name);
        }

        void finish() throws IOException {
            if (output == null) {
                Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
            } else {
                input.copyRawEntries(output, entry -> !replaced.contains(entry.getName()));
                output.finish();
            }
        }

        @Override
        public void close() throws IOException {
            try {
                if (output != null) {
                    output.close();
                }
            } finally {
                input.close();
            }
        }
    }

    private static Document parse(byte[] xml) throws IOException {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            return factory.newDocumentBuilder().parse(new ByteArrayInputStream(xml));
        } catch (SAXException e) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "所选 DOCX 的文本部件无效，无法生成原位标记");
        } catch (ParserConfigurationException e) {
            throw new IOException("无法读取 Word 文本部件", e);
        }
    }

    private static void writeXml(Document document, ZipArchiveOutputStream out) throws IOException {
        try {
            TransformerFactory factory = TransformerFactory.newInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            Transformer transformer = factory.newTransformer();
            transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
            transformer.transform(new DOMSource(document), new StreamResult(out));
        } catch (TransformerException e) {
            throw new IOException("无法写入 Word 原位标记", e);
        }
    }
}
