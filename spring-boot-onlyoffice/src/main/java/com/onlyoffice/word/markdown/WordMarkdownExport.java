package com.onlyoffice.word.markdown;

import com.onlyoffice.conversion.ConversionSourceStore;
import com.onlyoffice.document.comparison.ComparisonDocxPackage;
import com.onlyoffice.document.storage.LocalDocumentStore;
import com.onlyoffice.word.comparison.WordHyperlinkPart;
import com.onlyoffice.word.xml.WordFormattingStyles;
import com.onlyoffice.word.xml.WordInspectionXml;
import com.onlyoffice.word.xml.WordMarkPart;
import com.onlyoffice.word.xml.WordNumberingDefinitions;
import com.onlyoffice.word.xml.WordSectionStories;

import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import java.util.regex.Pattern;

import static com.onlyoffice.word.xml.WordFormattingValues.child;
import static com.onlyoffice.word.xml.WordFormattingValues.value;

/** 将授权的 Word 保存快照导出为 UTF-8 Markdown 正文。@author WangYunL */
@Service
public final class WordMarkdownExport {
    private static final int MAX_COLUMNS = 64;
    private static final int MAX_OUTPUT = 1024 * 1024;
    private static final String NUMBERING = "word/numbering.xml";
    private static final String PARAGRAPH = "p";
    private static final String TABLE = "tbl";
    private static final String DELETION = "del";
    private static final String MOVE_FROM = "moveFrom";
    private static final String LINE_BREAK = "\n";
    private static final Pattern UNESCAPED_PIPE = Pattern.compile("(?<!\\\\)\\|");
    private final ConversionSourceStore sources;

    WordMarkdownExport(ConversionSourceStore sources) {
        this.sources = sources;
    }

    public byte[] write(LocalDocumentStore.Document file) throws IOException {
        try (ConversionSourceStore.Source snapshot = sources.registerDocument(file)) {
            ComparisonDocxPackage.validate(snapshot.path);
            try (ZipSecureFile zip = new ZipSecureFile(snapshot.path.toFile())) {
                Document body = WordInspectionXml.body(zip);
                WordFormattingStyles styles = WordInspectionXml.styles(zip);
                WordMarkPart visible = new WordMarkPart(body);
                return sections(zip, visible, styles, visible.texts()).render(0, visible.paragraphCount());
            }
        } catch (IOException | IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "无法将 Word 正文导出为 Markdown", invalid);
        }
    }

    private static ResponseStatusException tooLarge() {
        return new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Word 正文或表格超过 Markdown 导出限制");
    }

    /** 章节与全文共享样式、超链接和编号部件，批次中只加载一次。@author WangYunL */
    public static Sections sections(ZipSecureFile zip, WordMarkPart part, WordFormattingStyles styles, List<String> texts) throws IOException {
        WordHyperlinkPart links = new WordHyperlinkPart(part, WordInspectionXml.xml(zip, WordSectionStories.RELS));
        WordNumberingDefinitions numbering = new WordNumberingDefinitions(WordInspectionXml.xml(zip, NUMBERING), styles);
        return new Sections(part, styles, links, numbering, texts);
    }

    /** 按同一正文可见段落坐标逐章渲染。@author WangYunL */
    public static final class Sections {
        private final WordMarkPart part;
        private final WordFormattingStyles styles;
        private final WordHyperlinkPart links;
        private final WordNumberingDefinitions numbering;
        private final Map<Element, Integer> indexes;
        private final List<String> texts;
        private final WordMarkdownMedia media;

        /**
         * 建立普通 Markdown 共用的正文索引，不读取图片数据。
         *
         * @param part 当前正文段落索引
         * @param styles 段落及游程样式
         * @param links 正文超链接范围
         * @param numbering 编号定义
         * @param texts 各段落可见文字
         * @author WangYunL
         * @since 2026-12-20
         */
        private Sections(WordMarkPart part, WordFormattingStyles styles, WordHyperlinkPart links,
                         WordNumberingDefinitions numbering, List<String> texts) {
            this.part = part;
            this.styles = styles;
            this.links = links;
            this.numbering = numbering;
            this.texts = texts;
            this.media = null;
            indexes = new IdentityHashMap<>(part.paragraphCount());
            for (int index = 0; index < part.paragraphCount(); index++) {
                indexes.put(part.paragraphElement(index), index);
            }
        }

        /**
         * 共享只读的段落、位置和样式信息，不改变原有纯文本渲染器的状态。
         *
         * @param source 同一保存快照的正文索引
         * @param media 图文包使用的媒体归档器
         * @author WangYunL
         * @since 2026-12-20
         */
        private Sections(Sections source, WordMarkdownMedia media) {
            part = source.part;
            styles = source.styles;
            links = source.links;
            numbering = source.numbering;
            indexes = source.indexes;
            texts = source.texts;
            this.media = media;
        }

        /**
         * 为本批章节启用同一份媒体目录，普通 Markdown 导出不绑定媒体。
         *
         * @param media 与当前正文使用同一保存快照的图片归档器
         * @return 已启用相对图片引用的章节渲染器
         * @author WangYunL
         * @since 2026-12-20
         */
        public Sections withMedia(WordMarkdownMedia media) {
            return new Sections(this, media);
        }

        public byte[] render(int first, int end) {
            Writer writer = new Writer(this, first, end);
            writer.blocks(child(part.document().getDocumentElement(), "body"));
            return writer.finish();
        }
    }

    /** 正文和表格复用可见段落索引，跳过被删除和作为移动来源的审阅文字。@author WangYunL */
    private static final class Writer {
        private final WordMarkPart part;
        private final WordFormattingStyles styles;
        private final WordHyperlinkPart links;
        private final WordMarkdownLists lists;
        private final WordMarkdownPictures pictures;
        private final Map<Element, Integer> indexes;
        private final List<String> texts;
        private final int first;
        private final int end;
        private final StringBuilder output = new StringBuilder();
        private boolean listBefore;

        /**
         * 按本次段落范围建立独立的列表计数器和行内图片队列。
         *
         * @param source 同一快照的正文、格式和可选媒体归档器
         * @param first 起始段落，含当前段
         * @param end 结束段落，不含当前段
         * @author WangYunL
         * @since 2026-12-20
         */
        Writer(Sections source, int first, int end) {
            part = source.part;
            styles = source.styles;
            links = source.links;
            lists = new WordMarkdownLists(source.numbering);
            pictures = new WordMarkdownPictures(source.media);
            indexes = source.indexes;
            texts = source.texts;
            this.first = first;
            this.end = end;
        }

        void blocks(Element parent) {
            for (Node node = parent == null ? null : parent.getFirstChild(); node != null; node = node.getNextSibling()) {
                if (!(node instanceof Element)) {
                    continue;
                }
                Element element = (Element) node;
                switch (WordMarkPart.wordName(node)) {
                    case PARAGRAPH: paragraph(element); break;
                    case TABLE: table(element); break;
                    case "sdt":
                    case "sdtContent":
                    case "customXml":
                    case "ins":
                    case "moveTo": blocks(element); break;
                    default: break;
                }
            }
        }

        private void append(String block, boolean list) {
            if (block.trim().isEmpty()) {
                return;
            }
            if (output.length() > 0) {
                output.append(listBefore && list ? "\n" : "\n\n");
            }
            listBefore = list;
            if (output.length() + block.length() > MAX_OUTPUT) {
                throw tooLarge();
            }
            output.append(block);
        }

        /**
         * 保留纯图片段落。选区之前只推进列表编号，不向归档器登记图片。
         *
         * @param element 正文段落节点
         * @author WangYunL
         * @since 2026-12-20
         */
        private void paragraph(Element element) {
            Integer index = indexes.get(element);
            if (index == null || index >= end) {
                return;
            }
            String raw = texts.get(index);
            pictures.read(element);
            if (raw.trim().isEmpty() && pictures.isEmpty()) {
                return;
            }
            String list = lists.prefix(element);
            if (index < first) {
                return;
            }
            int level = Math.min(6, styles.outlineLevel(element));
            WordFormattingStyles.Paragraph format = styles.paragraph(element, part.paragraphRuns(index));
            List<WordHyperlinkPart.Span> ranges = links.spans(index);
            boolean plainBlock = level == 0 && list.isEmpty() && ranges.isEmpty() && pictures.isEmpty();
            if (plainBlock && WordMarkdownInline.codeBlock(format) && raw.contains(LINE_BREAK)) {
                String fence = WordMarkdownInline.fence(raw, 3);
                append(fence + "\n" + raw + (raw.endsWith("\n") ? "" : "\n") + fence, false);
                return;
            }
            String inline = WordMarkdownInline.render(raw, format, ranges, level > 0, pictures).trim();
            if (level > 0) {
                StringBuilder heading = new StringBuilder(level + inline.length() + 1);
                for (int count = 0; count < level; count++) {
                    heading.append('#');
                }
                append(heading.append(' ').append(inline).toString(), false);
            } else {
                append(list + inline, !list.isEmpty());
            }
        }

        /** 展开横向合并占位，首行作为 GFM 表头，保留正文行顺序。@author WangYunL */
        private void table(Element table) {
            List<List<String>> rows = new ArrayList<>();
            int width = 0;
            for (Node node = table.getFirstChild(); node != null; node = node.getNextSibling()) {
                if ("tr".equals(WordMarkPart.wordName(node)) && rowIncluded(node)) {
                    List<String> row = cells(node);
                    if (!row.isEmpty()) {
                        width = Math.max(width, row.size());
                        rows.add(row);
                    }
                }
            }
            if (rows.isEmpty()) {
                return;
            }
            List<String> dividers = new ArrayList<>(width);
            for (int column = 0; column < width; column++) {
                dividers.add("---");
            }
            StringJoiner lines = new StringJoiner("\n");
            int length = 0;
            for (int index = 0; index < rows.size(); index++) {
                String line = tableRow(rows.get(index), width);
                if (index == 0) {
                    lines.add(line).add(tableRow(dividers, width));
                } else {
                    lines.add(line);
                }
                length += line.length() + 1;
                if (length > MAX_OUTPUT) {
                    throw tooLarge();
                }
            }
            append(lines.toString(), false);
        }

        private List<String> cells(Node row) {
            List<String> output = new ArrayList<>();
            for (Node node = row.getFirstChild(); node != null; node = node.getNextSibling()) {
                if ("tc".equals(WordMarkPart.wordName(node))) {
                    Element cell = (Element) node;
                    int span = span(cell);
                    if (output.size() + span > MAX_COLUMNS) {
                        throw tooLarge();
                    }
                    StringJoiner paragraphs = new StringJoiner(" / ");
                    cellText(cell, paragraphs);
                    output.add(paragraphs.toString());
                    for (int offset = 1; offset < span; offset++) {
                        output.add("");
                    }
                }
            }
            return output;
        }

        /** 章节边界切到表格时只保留与选段相交的行以及行内所选段落。@author WangYunL */
        private boolean rowIncluded(Node node) {
            if (first == 0 && end == texts.size()) {
                return true;
            }
            Integer index = indexes.get(node);
            if (index != null) {
                return index >= first && index < end;
            }
            for (Node child = node.getFirstChild(); child != null; child = child.getNextSibling()) {
                if (rowIncluded(child)) {
                    return true;
                }
            }
            return false;
        }

        /**
         * 仅在选中章节内输出单元格段落，图片与文字使用同一行内渲染逻辑。
         *
         * @param parent 单元格或其下的内容容器
         * @param output 当前单元格各段落的拼接结果
         * @author WangYunL
         * @since 2026-12-20
         */
        private void cellText(Element parent, StringJoiner output) {
            for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
                if (!(node instanceof Element)) {
                    continue;
                }
                Element element = (Element) node;
                String name = WordMarkPart.wordName(node);
                if (PARAGRAPH.equals(name)) {
                    Integer index = indexes.get(element);
                    if (index != null && index >= first && index < end) {
                        pictures.read(element);
                        if (texts.get(index).trim().isEmpty() && pictures.isEmpty()) {
                            continue;
                        }
                        WordFormattingStyles.Paragraph format = styles.paragraph(element, part.paragraphRuns(index));
                        String inline = WordMarkdownInline.render(texts.get(index), format, links.spans(index), false, pictures);
                        output.add(UNESCAPED_PIPE.matcher(inline.replace("\n", " / ").trim()).replaceAll("\\\\|"));
                    }
                } else if (!name.isEmpty() && !DELETION.equals(name) && !MOVE_FROM.equals(name)) {
                    cellText(element, output);
                }
            }
        }

        private static int span(Element cell) {
            String raw = value(child(child(cell, "tcPr"), "gridSpan"));
            try {
                return Math.max(1, Math.min(MAX_COLUMNS + 1, Integer.parseInt(raw)));
            } catch (NumberFormatException ignored) {
                return 1;
            }
        }

        private static String tableRow(List<String> cells, int width) {
            StringJoiner line = new StringJoiner(" | ", "| ", " |");
            for (int index = 0; index < width; index++) {
                line.add(index < cells.size() ? cells.get(index) : "");
            }
            return line.toString();
        }

        byte[] finish() {
            if (output.length() == 0) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Word 中没有可导出的正文");
            }
            return output.append('\n').toString().getBytes(StandardCharsets.UTF_8);
        }
    }
}
