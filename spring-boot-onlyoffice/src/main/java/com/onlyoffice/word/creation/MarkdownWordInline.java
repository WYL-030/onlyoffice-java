package com.onlyoffice.word.creation;

import com.vladsch.flexmark.ast.AutoLink;
import com.vladsch.flexmark.ast.Code;
import com.vladsch.flexmark.ast.Emphasis;
import com.vladsch.flexmark.ast.HardLineBreak;
import com.vladsch.flexmark.ast.HtmlEntity;
import com.vladsch.flexmark.ast.Image;
import com.vladsch.flexmark.ast.ImageRef;
import com.vladsch.flexmark.ast.Link;
import com.vladsch.flexmark.ast.LinkRef;
import com.vladsch.flexmark.ast.Reference;
import com.vladsch.flexmark.ast.SoftLineBreak;
import com.vladsch.flexmark.ast.StrongEmphasis;
import com.vladsch.flexmark.ast.Text;
import com.vladsch.flexmark.util.ast.Node;

import org.apache.poi.xwpf.usermodel.UnderlinePatterns;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;

import java.net.URI;
import java.net.URISyntaxException;

/** 将行内语法转为 Word 字符格式，保留纯文本且不获取外部资源。@author WangYunL */
public final class MarkdownWordInline {
    static final int BOLD = 1;
    static final int ITALIC = 2;
    static final int MONO = 4;
    private static final int MAX_LINK = 2048;

    private MarkdownWordInline() {
    }

    static void children(Node parent, XWPFParagraph paragraph, int flags, String href) {
        for (Node node = parent.getFirstChild(); node != null; node = node.getNext()) {
            if (node instanceof StrongEmphasis) {
                children(node, paragraph, flags | BOLD, href);
            } else if (node instanceof Emphasis) {
                children(node, paragraph, flags | ITALIC, href);
            } else if (node instanceof Link) {
                children(node, paragraph, flags, link(((Link) node).getUrl().unescape()));
            } else if (node instanceof LinkRef) {
                Reference definition = ((LinkRef) node).getReferenceNode(node.getDocument());
                children(node, paragraph, flags, definition == null ? null : link(definition.getUrl().unescape()));
            } else if (node instanceof AutoLink) {
                String address = ((AutoLink) node).getText().unescape();
                text(paragraph, address, flags, link(address));
            } else if (node instanceof Image || node instanceof ImageRef) {
                if (node.hasChildren()) {
                    children(node, paragraph, flags, null);
                } else {
                    text(paragraph, "[图片]", flags, null);
                }
            } else if (node instanceof Code) {
                text(paragraph, ((Code) node).getText().toString(), flags | MONO, href);
            } else if (node instanceof SoftLineBreak) {
                text(paragraph, " ", flags, href);
            } else if (node instanceof HardLineBreak) {
                paragraph.createRun().addBreak();
            } else if (node instanceof Text || node instanceof HtmlEntity) {
                text(paragraph, node.getChars().unescape(), flags, href);
            } else if (node.hasChildren()) {
                children(node, paragraph, flags, href);
            } else {
                text(paragraph, node.getChars().toString(), flags, href);
            }
        }
    }

    /** 代码块等字面文本分行输出；制表符使用原生 Word 标签。@author WangYunL */
    public static void text(XWPFParagraph paragraph, String content, int flags, String href) {
        if (content.isEmpty()) {
            return;
        }
        if (content.codePoints().anyMatch(MarkdownWordRequest::unsupportedCharacter)) {
            StringBuilder safe = new StringBuilder();
            content.codePoints().filter(code -> !MarkdownWordRequest.unsupportedCharacter(code)).forEach(safe::appendCodePoint);
            content = safe.toString();
        }
        XWPFRun run = href == null ? paragraph.createRun() : paragraph.createHyperlinkRun(href);
        run.setBold((flags & BOLD) != 0);
        run.setItalic((flags & ITALIC) != 0);
        if ((flags & MONO) != 0) {
            run.setFontFamily("Consolas");
        }
        if (href != null) {
            run.setUnderline(UnderlinePatterns.SINGLE);
            run.setColor("0563C1");
        }
        String[] lines = content.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        for (int index = 0; index < lines.length; index++) {
            if (index != 0) {
                run.addBreak();
            }
            String[] parts = lines[index].split("\t", -1);
            for (int part = 0; part < parts.length; part++) {
                if (part != 0) {
                    run.addTab();
                }
                if (!parts[part].isEmpty()) {
                    run.setText(parts[part]);
                }
            }
        }
    }

    private static String link(String value) {
        if (value.length() > MAX_LINK) {
            return null;
        }
        try {
            URI uri = new URI(value);
            String scheme = uri.getScheme();
            boolean web = "http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme);
            return web && uri.getHost() != null && uri.getUserInfo() == null ? uri.toASCIIString() : null;
        } catch (URISyntaxException invalid) {
            return null;
        }
    }
}
