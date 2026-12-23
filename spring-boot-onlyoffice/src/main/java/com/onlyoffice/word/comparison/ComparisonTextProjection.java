package com.onlyoffice.word.comparison;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.xml.sax.Attributes;
import org.xml.sax.SAXException;
import org.xml.sax.XMLReader;
import org.xml.sax.helpers.DefaultHandler;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import javax.xml.XMLConstants;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.parsers.SAXParserFactory;

/** 将同一份 Word 修订稿投影为原稿与新版的正文，保留真实增删方向。@author WangYunL */
final class ComparisonTextProjection extends DefaultHandler {
    private static final String WORD = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    private static final String STRICT_WORD = "http://purl.oclc.org/ooxml/wordprocessingml/main";
    private static final String COMPAT = "http://schemas.openxmlformats.org/markup-compatibility/2006";
    private static final String MATH = "http://schemas.openxmlformats.org/officeDocument/2006/math";
    private static final String STRICT_MATH = "http://purl.oclc.org/ooxml/officeDocument/math";
    private static final String PARAGRAPH = "p";
    private static final String ROW = "tr";
    private static final String CELL = "tc";
    private static final String BODY = "body";
    private static final String RUN_PROPERTIES = "rPr";
    private static final String RUN = "r";
    private static final String CHOICE = "Choice";
    private static final String FALLBACK = "Fallback";
    private static final String EQUATION = "oMath";
    private static final String PARAGRAPH_PROPERTIES = "pPr";
    private static final String ROW_PROPERTIES = "trPr";
    private static final String CELL_PROPERTIES = "tcPr";
    private static final int OLD = 1;
    private static final int NEW = 2;
    private static final int BOTH = OLD | NEW;
    private static final int MAX_XML_BYTES = 8 * 1024 * 1024;
    private static final int MAX_CHARS = 1000000;
    private static final int MAX_PARTS = 50000;
    private static final int MAX_BLOCKS = 10000;
    private static final int MAX_DEPTH = 128;
    private static final int MAX_ELEMENTS = 300000;

    private final Alignment alignment = new Alignment();
    private Frame current = new Frame(null, "");
    private int elements;
    private int depth;
    private int chars;
    private int parts;
    private int blocks;
    private boolean foundBody;

    private ComparisonTextProjection() {
    }

    /** 仅展开中央目录指定的有限长度正文；解析器拒绝文档类型和外部实体。@author WangYunL */
    static Map<String, Object> read(Path path) throws IOException {
        byte[] body;
        try (ZipFile zip = new ZipFile(path.toFile())) {
            ZipEntry entry = zip.getEntry("word/document.xml");
            if (entry == null || entry.getSize() <= 0) {
                throw new IOException("修订稿缺少正文");
            }
            if (entry.getSize() > MAX_XML_BYTES) {
                throw tooLarge();
            }
            body = new byte[(int) entry.getSize()];
            try (DataInputStream input = new DataInputStream(zip.getInputStream(entry))) {
                input.readFully(body);
                if (input.read() != -1) {
                    throw new IOException("修订稿正文长度无效");
                }
            }
        }
        ComparisonTextProjection projection = new ComparisonTextProjection();
        try {
            SAXParserFactory factory = SAXParserFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            XMLReader reader = factory.newSAXParser().getXMLReader();
            reader.setContentHandler(projection);
            reader.setErrorHandler(projection);
            reader.parse(new org.xml.sax.InputSource(new ByteArrayInputStream(body)));
        } catch (SAXException | ParserConfigurationException e) {
            throw new IOException("无法读取修订稿正文", e);
        }
        if (!projection.foundBody) {
            throw new IOException("修订稿不含 Word 正文节点");
        }
        projection.alignment.finish();
        return Collections.<String, Object>singletonMap("rows", projection.alignment.rows);
    }

    private static ResponseStatusException tooLarge() {
        return new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE,
            "正文超出左右对照的显示上限，可使用 Word 修订视图或下载修订稿");
    }

    @Override
    public void startElement(String uri, String local, String qName, Attributes attributes) {
        if (++depth > MAX_DEPTH || ++elements > MAX_ELEMENTS) {
            throw tooLarge();
        }
        boolean word = WORD.equals(uri) || STRICT_WORD.equals(uri);
        Frame frame = new Frame(current, word ? local : "");
        current = frame;
        if (frame.ignored) {
            return;
        }
        if (word && BODY.equals(local)) {
            foundBody = true;
            frame.body = true;
        }
        if (!frame.body) {
            return;
        }
        if (COMPAT.equals(uri)) {
            // AlternateContent 的 Choice 与 Fallback 代表同一对象，只取第一个分支。@author WangYunL
            if (CHOICE.equals(local) || FALLBACK.equals(local)) {
                frame.ignored = frame.parent.branchTaken;
                frame.parent.branchTaken = true;
            }
        } else if (word) {
            startWord(frame, local);
        } else if (isMathNamespace(uri) && EQUATION.equals(local)) {
            object(frame, "〔公式〕");
        }
    }

    private static boolean isMathNamespace(String uri) {
        return MATH.equals(uri) || STRICT_MATH.equals(uri);
    }

    private void startWord(Frame frame, String name) {
        switch (name) {
            case "ins":
            case "moveTo":
            case "cellIns":
                revision(frame, NEW);
                break;
            case "del":
            case "moveFrom":
            case "cellDel":
                revision(frame, OLD);
                break;
            case PARAGRAPH:
            case ROW:
            case CELL:
                if (++blocks > MAX_BLOCKS) {
                    throw tooLarge();
                }
                frame.block = new Pair();
                frame.breakMask = frame.mask;
                break;
            case "delText":
                frame.mask &= OLD;
                frame.capture = frame.parent.block != null;
                break;
            case "t":
                frame.capture = frame.parent.block != null;
                break;
            case "tab":
                runCharacter(frame, "\t");
                break;
            case "br":
            case "cr":
                runCharacter(frame, "\n");
                break;
            case "noBreakHyphen":
                runCharacter(frame, "\u2011");
                break;
            case "softHyphen":
                runCharacter(frame, "\u00ad");
                break;
            case "drawing":
            case "pict":
                object(frame, "〔图片或图形〕");
                break;
            case "object":
                object(frame, "〔嵌入对象〕");
                break;
            case "sym":
                object(frame, "〔符号〕");
                break;
            default:
                // 属性历史保存着旧副本，只处理当前属性中的行、单元格与段落标记。@author WangYunL
                frame.ignored = name.endsWith("PrChange");
                break;
        }
    }

    private void runCharacter(Frame frame, String text) {
        if (RUN.equals(frame.parent.name)) {
            append(frame, text);
        }
    }

    private void object(Frame frame, String label) {
        append(frame, label);
        frame.ignored = true;
    }

    private static void revision(Frame frame, int side) {
        Frame parent = frame.parent;
        if (RUN_PROPERTIES.equals(parent.name) && PARAGRAPH_PROPERTIES.equals(parent.parent.name)) {
            parent.parent.parent.breakMask &= side;
        } else if (ROW_PROPERTIES.equals(parent.name) || CELL_PROPERTIES.equals(parent.name)) {
            parent.parent.mask &= side;
            parent.parent.breakMask &= side;
        } else {
            frame.mask &= side;
        }
    }

    @Override
    public void characters(char[] value, int start, int length) {
        if (current.capture && !current.ignored && length > 0) {
            append(current, new String(value, start, length));
        }
    }

    private void append(Frame frame, String text) {
        if (frame.block == null || frame.mask == 0) {
            return;
        }
        chars += text.length();
        if (chars > MAX_CHARS || ++parts > MAX_PARTS) {
            throw tooLarge();
        }
        frame.block.append(text, frame.mask);
    }

    @Override
    public void endElement(String uri, String local, String qName) {
        Frame frame = current;
        current = frame.parent;
        depth--;
        if (frame.ignored || frame.block == null || frame.block == current.block) {
            return;
        }
        // 表格按物理行输出，单元格用制表符分隔，格内多段用换行分隔。@author WangYunL
        if (current.block != null) {
            current.block.join(frame.block, frame.mask, frame.breakMask, CELL.equals(frame.name) ? "\t" : "\n");
        } else if (PARAGRAPH.equals(frame.name) || ROW.equals(frame.name)) {
            alignment.accept(frame.block, frame.mask, frame.breakMask);
        }
    }

    /** 栈帧向子节点传递可见列、当前文本容器及跳过标记。@author WangYunL */
    private static final class Frame {
        final Frame parent;
        final String name;
        int mask;
        int breakMask;
        boolean body;
        boolean ignored;
        boolean capture;
        boolean branchTaken;
        Pair block;

        Frame(Frame parent, String name) {
            this.parent = parent;
            this.name = name;
            this.mask = parent == null ? BOTH : parent.mask;
            if (parent != null) {
                body = parent.body;
                ignored = parent.ignored;
                block = parent.block;
            }
        }
    }

    /** 可连续合并的正文片段，只将文本和修订态交给 JSON 序列化。@author WangYunL */
    static final class Span {
        private final StringBuilder text;
        private final boolean changed;

        Span(String value, boolean changed) {
            this.text = new StringBuilder(value);
            this.changed = changed;
        }

        public String getText() { return text.toString(); }
        public boolean isChanged() { return changed; }
    }

    /** 一侧段落的片段，保留段落末尾标记决定的格内分隔状态。@author WangYunL */
    private static final class Line {
        final List<Span> spans = new ArrayList<>();
        boolean separator;

        void append(String text, boolean changed) {
            Span last = spans.isEmpty() ? null : spans.get(spans.size() - 1);
            if (last != null && last.changed == changed) {
                last.text.append(text);
            } else {
                spans.add(new Span(text, changed));
            }
        }

        void join(Line child, boolean included, boolean boundary, String delim) {
            if (!included) {
                return;
            }
            if (separator) {
                append(delim, false);
            }
            spans.addAll(child.spans);
            separator = boundary;
        }
    }

    /** 同一 Word 段落、单元格或表格行的两个投影。@author WangYunL */
    private static final class Pair {
        final Line left = new Line();
        final Line right = new Line();

        void append(String text, int mask) {
            if ((mask & OLD) != 0) {
                left.append(text, mask != BOTH);
            }
            if ((mask & NEW) != 0) {
                right.append(text, mask != BOTH);
            }
        }

        int present(int mask, int boundary) {
            if (left.spans.isEmpty() && right.spans.isEmpty()) {
                return mask & boundary;
            }
            return (left.spans.isEmpty() ? 0 : OLD) | (right.spans.isEmpty() ? 0 : NEW);
        }

        void join(Pair child, int mask, int boundary, String delim) {
            int included = child.present(mask, boundary);
            left.join(child.left, (included & OLD) != 0, (boundary & OLD) != 0, delim);
            right.join(child.right, (included & NEW) != 0, (boundary & NEW) != 0, delim);
        }
    }

    /** 一行左右内容；空数组表示这一侧无对应段落。@author WangYunL */
    static final class Row {
        private final List<Span> original;
        private final List<Span> revised;

        Row(List<Span> original, List<Span> revised) {
            this.original = original;
            this.revised = revised;
        }

        public List<Span> getOriginal() { return original; }
        public List<Span> getRevised() { return revised; }
    }

    /** 共同段落作为锚点，两锚点间整段删除与新增按原有顺序左右配对。@author WangYunL */
    private static final class Alignment {
        final List<Row> rows = new ArrayList<>();
        final List<List<Span>> oldLines = new ArrayList<>();
        final List<List<Span>> newLines = new ArrayList<>();
        List<Span> oldPending = new ArrayList<>();
        List<Span> newPending = new ArrayList<>();

        void accept(Pair block, int mask, int boundary) {
            int present = block.present(mask, boundary);
            if (present == BOTH && oldPending.isEmpty() && newPending.isEmpty()) {
                flush();
            }
            oldPending = collect(block.left, oldPending, oldLines, (present & OLD) != 0, (boundary & OLD) != 0);
            newPending = collect(block.right, newPending, newLines, (present & NEW) != 0, (boundary & NEW) != 0);
            if (present == BOTH && boundary == BOTH) {
                flush();
            }
        }

        private static List<Span> collect(Line line, List<Span> pending, List<List<Span>> completed,
                                          boolean present, boolean boundary) {
            pending.addAll(line.spans);
            boolean noLine = !present && pending.isEmpty();
            if (!boundary || noLine) {
                return pending;
            }
            if (pending.isEmpty()) {
                pending.add(new Span("", false));
            }
            completed.add(pending);
            return new ArrayList<>();
        }

        void finish() {
            if (!oldPending.isEmpty()) {
                oldLines.add(oldPending);
            }
            if (!newPending.isEmpty()) {
                newLines.add(newPending);
            }
            flush();
        }

        private void flush() {
            int count = Math.max(oldLines.size(), newLines.size());
            for (int index = 0; index < count; index++) {
                rows.add(new Row(index < oldLines.size() ? oldLines.get(index) : Collections.emptyList(),
                    index < newLines.size() ? newLines.get(index) : Collections.emptyList()));
            }
            oldLines.clear();
            newLines.clear();
        }
    }
}
