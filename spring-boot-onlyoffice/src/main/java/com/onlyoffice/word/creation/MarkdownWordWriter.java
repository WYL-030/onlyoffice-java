package com.onlyoffice.word.creation;

import com.vladsch.flexmark.ast.BlockQuote;
import com.vladsch.flexmark.ast.FencedCodeBlock;
import com.vladsch.flexmark.ast.Heading;
import com.vladsch.flexmark.ast.IndentedCodeBlock;
import com.vladsch.flexmark.ast.ListBlock;
import com.vladsch.flexmark.ast.OrderedList;
import com.vladsch.flexmark.ast.Paragraph;
import com.vladsch.flexmark.ast.Reference;
import com.vladsch.flexmark.ext.tables.TableBlock;
import com.vladsch.flexmark.ext.tables.TableBody;
import com.vladsch.flexmark.ext.tables.TableCell;
import com.vladsch.flexmark.ext.tables.TableHead;
import com.vladsch.flexmark.ext.tables.TableRow;
import com.vladsch.flexmark.ext.tables.TablesExtension;
import com.vladsch.flexmark.parser.Parser;
import com.vladsch.flexmark.util.ast.Node;
import com.vladsch.flexmark.util.options.MutableDataSet;

import org.apache.poi.xwpf.usermodel.ParagraphAlignment;
import org.apache.poi.xwpf.usermodel.XWPFAbstractNum;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFNumbering;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFStyle;
import org.apache.poi.xwpf.usermodel.XWPFStyles;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTAbstractNum;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTLvl;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTStyle;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTblGrid;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STNumberFormat;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STStyleType;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 将 Markdown 块转换为可编辑的 Word 段落、列表与表格。@author WangYunL */
public final class MarkdownWordWriter {
    private static final int MAX_NODES = 8000;
    private static final int MAX_DEPTH = 32;
    private static final int MAX_COLUMNS = 32;
    private static final int MAX_ROWS = 300;
    private static final int MAX_HEADING_LEVEL = 6;
    private static final int INDENT = 360;
    private static final int TABLE_WIDTH = 9000;
    private static final String HEADING = "Heading";
    private static final String NORMAL = "Normal";
    private static final Parser PARSER = Parser.builder(new MutableDataSet()
        .set(Parser.EXTENSIONS, Collections.singletonList(TablesExtension.create()))
        .set(TablesExtension.COLUMN_SPANS, false)
        .set(TablesExtension.APPEND_MISSING_COLUMNS, true)
        .set(TablesExtension.DISCARD_EXTRA_COLUMNS, true)).build();
    private final XWPFDocument document;
    private int inspected;
    private int listId;

    private MarkdownWordWriter(XWPFDocument document) {
        this.document = document;
    }

    public static byte[] write(String markdown) throws IOException {
        Node root = PARSER.parse(markdown);
        try (XWPFDocument document = new XWPFDocument(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            MarkdownWordWriter writer = new MarkdownWordWriter(document);
            writer.validate(root, 0);
            writer.headings();
            writer.blocks(root, 0);
            if (document.getBodyElements().isEmpty()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Markdown 没有可写入的正文");
            }
            document.write(output);
            return output.toByteArray();
        }
    }

    private void validate(Node root, int depth) {
        if (++inspected > MAX_NODES || depth > MAX_DEPTH) {
            throw tooLarge("Markdown 段落、列表或表格的层级过多");
        }
        for (Node node = root.getFirstChild(); node != null; node = node.getNext()) {
            validate(node, depth + 1);
        }
    }

    private void headings() {
        XWPFStyles styles = document.createStyles();
        CTStyle normal = CTStyle.Factory.newInstance();
        normal.setStyleId(NORMAL);
        normal.setType(STStyleType.PARAGRAPH);
        normal.setDefault(true);
        normal.addNewName().setVal(NORMAL);
        styles.addStyle(new XWPFStyle(normal));
        for (int level = 1; level <= MAX_HEADING_LEVEL; level++) {
            CTStyle style = CTStyle.Factory.newInstance();
            style.setStyleId(HEADING + level);
            style.setType(STStyleType.PARAGRAPH);
            style.addNewName().setVal("heading " + level);
            style.addNewBasedOn().setVal(NORMAL);
            style.addNewPPr().addNewOutlineLvl().setVal(BigInteger.valueOf(level - 1));
            styles.addStyle(new XWPFStyle(style));
        }
    }

    private void blocks(Node root, int indent) {
        for (Node node = root.getFirstChild(); node != null; node = node.getNext()) {
            block(node, indent);
        }
    }

    private void block(Node node, int indent) {
        if (node instanceof ListBlock) {
            list((ListBlock) node, indent);
        } else if (node instanceof BlockQuote) {
            blocks(node, indent + 1);
        } else if (node instanceof TableBlock) {
            table((TableBlock) node);
        } else if (!(node instanceof Reference)) {
            paragraphBlock(node, paragraph(indent));
        }
    }

    private void paragraphBlock(Node node, XWPFParagraph paragraph) {
        if (node instanceof Heading) {
            int level = ((Heading) node).getLevel();
            paragraph.setStyle(HEADING + level);
            paragraph.setSpacingBefore(140);
            MarkdownWordInline.children(node, paragraph, MarkdownWordInline.BOLD, null);
            paragraph.getRuns().forEach(run -> run.setFontSize(24 - level * 2));
        } else if (node instanceof Paragraph) {
            MarkdownWordInline.children(node, paragraph, 0, null);
        } else if (node instanceof FencedCodeBlock || node instanceof IndentedCodeBlock) {
            String content = ((com.vladsch.flexmark.util.ast.Block) node).getContentChars().toString();
            MarkdownWordInline.text(paragraph, content, MarkdownWordInline.MONO, null);
        } else {
            MarkdownWordInline.text(paragraph, node.getChars().toString(), 0, null);
        }
    }

    private XWPFParagraph paragraph(int depth) {
        XWPFParagraph paragraph = document.createParagraph();
        if (depth > 0) {
            paragraph.setIndentationLeft(depth * INDENT);
        }
        return paragraph;
    }

    /** 每张列表有独立编号实例，起始编号和列表嵌套在 Word 中保持可编辑。@author WangYunL */
    private void list(ListBlock source, int depth) {
        XWPFNumbering numbering = document.getNumbering() == null ? document.createNumbering() : document.getNumbering();
        BigInteger id = BigInteger.valueOf(++listId);
        CTAbstractNum definition = CTAbstractNum.Factory.newInstance();
        definition.setAbstractNumId(id);
        CTLvl level = definition.addNewLvl();
        level.setIlvl(BigInteger.ZERO);
        boolean ordered = source instanceof OrderedList;
        level.addNewStart().setVal(BigInteger.valueOf(ordered ? ((OrderedList) source).getStartNumber() : 1));
        level.addNewNumFmt().setVal(ordered ? STNumberFormat.DECIMAL : STNumberFormat.BULLET);
        level.addNewLvlText().setVal(ordered ? "%1." : "•");
        level.addNewPPr().addNewInd().setLeft(BigInteger.valueOf((depth + 1L) * INDENT));
        level.getPPr().getInd().setHanging(BigInteger.valueOf(180));
        numbering.addAbstractNum(new XWPFAbstractNum(definition));
        BigInteger numId = numbering.addNum(id);
        for (Node item = source.getFirstChild(); item != null; item = item.getNext()) {
            boolean started = false;
            for (Node child = item.getFirstChild(); child != null; child = child.getNext()) {
                if (!started && child instanceof Paragraph) {
                    XWPFParagraph paragraph = paragraph(0);
                    paragraph.setNumID(numId);
                    paragraphBlock(child, paragraph);
                    started = true;
                } else {
                    if (!started) {
                        paragraph(0).setNumID(numId);
                        started = true;
                    }
                    block(child, depth + 1);
                }
            }
        }
    }

    private void table(TableBlock block) {
        List<TableRow> rows = new ArrayList<>();
        int columns = 0;
        for (Node part = block.getFirstChild(); part != null; part = part.getNext()) {
            if (!(part instanceof TableHead) && !(part instanceof TableBody)) {
                continue;
            }
            for (Node row = part.getFirstChild(); row != null; row = row.getNext()) {
                if (row instanceof TableRow) {
                    rows.add((TableRow) row);
                    int count = 0;
                    for (Node cell = row.getFirstChild(); cell != null; cell = cell.getNext()) {
                        count += cell instanceof TableCell ? 1 : 0;
                    }
                    columns = Math.max(columns, count);
                }
            }
        }
        if (rows.size() > MAX_ROWS || columns > MAX_COLUMNS) {
            throw tooLarge("单张 Markdown 表格最多 300 行、32 列");
        }
        if (rows.isEmpty() || columns == 0) {
            return;
        }
        XWPFTable table = document.createTable(rows.size(), columns);
        // OOXML 表格包含明确的列网格，供 Word 和 ONLYOFFICE 原位编辑。@author WangYunL
        CTTblGrid grid = table.getCTTbl().addNewTblGrid();
        BigInteger width = BigInteger.valueOf(TABLE_WIDTH / columns);
        for (int index = 0; index < columns; index++) {
            grid.addNewGridCol().setW(width);
        }
        for (int index = 0; index < rows.size(); index++) {
            int column = 0;
            for (Node child = rows.get(index).getFirstChild(); child != null; child = child.getNext()) {
                if (child instanceof TableCell) {
                    tableCell((TableCell) child, table.getRow(index).getCell(column++));
                }
            }
        }
    }

    private static void tableCell(TableCell source, XWPFTableCell cell) {
        XWPFParagraph paragraph = cell.getParagraphs().get(0);
        if (TableCell.Alignment.CENTER == source.getAlignment()) {
            paragraph.setAlignment(ParagraphAlignment.CENTER);
        } else if (TableCell.Alignment.RIGHT == source.getAlignment()) {
            paragraph.setAlignment(ParagraphAlignment.RIGHT);
        }
        if (source.isHeader()) {
            cell.setColor("E8EFFB");
        }
        MarkdownWordInline.children(source, paragraph, source.isHeader() ? MarkdownWordInline.BOLD : 0, null);
    }

    private static ResponseStatusException tooLarge(String message) {
        return new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, message);
    }
}
