package com.onlyoffice.word.markdown;

import com.onlyoffice.word.comparison.WordHyperlinkPart;
import com.onlyoffice.word.xml.WordFormattingStyles;
import com.onlyoffice.word.xml.WordFormattingValues;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 使用既有可见文字、游程样式与关系解析生成 Markdown 行内内容。@author WangYunL */
final class WordMarkdownInline {
    private static final int BOLD = 1;
    private static final int ITALIC = 2;
    private static final int CODE = 4;
    private static final String CONSOLAS = "consolas";
    private static final String COURIER = "courier new";
    private static final Pattern TICKS = Pattern.compile("`+");
    private static final Pattern MARKUP = Pattern.compile("[\\\\`*_{}\\[\\]()<>#!|~]");
    private static final Pattern BLOCK_MARKER = Pattern.compile("(?m)^(\\s*(?:[-+>]|\\d{1,9}[.)]))(?=\\s)");

    private WordMarkdownInline() {
    }

    /**
     * 按链接范围依序输出可见文本和图片。边界上的图片不借用相邻文字的链接。
     *
     * @param text 段落可见文字
     * @param styles 原始游程样式
     * @param links 按文字偏移排列的链接
     * @param heading 是否为标题
     * @param pictures 当前段落按文档顺序排列的图片
     * @return 保留原始图片位置的 Markdown 行内内容
     * @author WangYunL
     * @since 2026-12-20
     */
    static String render(String text, WordFormattingStyles.Paragraph styles, List<WordHyperlinkPart.Span> links, boolean heading,
                         WordMarkdownPictures pictures) {
        StringBuilder output = new StringBuilder();
        int offset = 0;
        for (WordHyperlinkPart.Span link : links) {
            int start = Math.max(offset, link.start);
            int end = Math.min(text.length(), link.end());
            if (end <= start) {
                continue;
            }
            output.append(range(text, styles, offset, start, heading, pictures));
            pictures.appendAt(output, start);
            String linked = range(text, styles, start, end, heading, pictures);
            String destination = webLink(link.destination.target);
            if (destination == null || linked.trim().isEmpty()) {
                output.append(linked);
            } else {
                output.append('[').append(linked).append("](<").append(destination).append(">)");
            }
            offset = end;
        }
        output.append(range(text, styles, offset, text.length(), heading, pictures));
        pictures.appendAt(output, text.length());
        return output.toString();
    }

    /**
     * 在图片处断开样式标记，避免图片语法被包入代码或粗体文字。
     *
     * @param text 段落可见文字
     * @param styles 原始游程样式
     * @param start 起始文字偏移
     * @param end 结束偏移，不含该位置的图片
     * @param heading 是否为标题
     * @param pictures 由前至后消费的图片位置队列
     * @return 本段文字及范围内的图片引用
     * @author WangYunL
     * @since 2026-12-20
     */
    private static String range(String text, WordFormattingStyles.Paragraph styles, int start, int end, boolean heading,
                                WordMarkdownPictures pictures) {
        if (pictures.nextOffset() >= end) {
            return styled(text, styles, start, end, heading);
        }
        StringBuilder result = new StringBuilder();
        int offset = start;
        while (pictures.nextOffset() < end) {
            int split = pictures.nextOffset();
            result.append(styled(text, styles, offset, split, heading));
            pictures.appendAt(result, split);
            offset = split;
        }
        return result.append(styled(text, styles, offset, end, heading)).toString();
    }

    /** 相邻同格式文字合并为一个片段，避免跨游程产生冲突的 Markdown 标记。@author WangYunL */
    private static String styled(String text, WordFormattingStyles.Paragraph styles, int start, int end, boolean heading) {
        StringBuilder output = new StringBuilder();
        List<WordFormattingStyles.Span> spans = styles.spans;
        int index = styles.spanAt(start);
        int offset = start;
        while (offset < end && index < spans.size()) {
            int format = format(spans.get(index).values, heading);
            int next = index + 1;
            while (spans.get(next - 1).end < end && next < spans.size() && format(spans.get(next).values, heading) == format) {
                next++;
            }
            int limit = Math.min(end, spans.get(next - 1).end);
            output.append(mark(text.substring(offset, limit), format));
            offset = limit;
            index = next;
        }
        return output.append(escape(text.substring(offset, end))).toString();
    }

    private static int format(Map<WordFormattingValues.Field, String> values, boolean heading) {
        String font = values.getOrDefault(WordFormattingValues.Field.ASCII_FONT, "").toLowerCase(Locale.ROOT);
        if (CONSOLAS.equals(font) || COURIER.equals(font)) {
            return CODE;
        }
        int bold = !heading && "是".equals(values.get(WordFormattingValues.Field.BOLD)) ? BOLD : 0;
        int italic = "是".equals(values.get(WordFormattingValues.Field.ITALIC)) ? ITALIC : 0;
        return bold | italic;
    }

    private static String mark(String text, int flags) {
        if (flags == 0) {
            return escape(text);
        }
        int left = 0;
        int right = text.length();
        while (left < right && Character.isWhitespace(text.charAt(left))) {
            left++;
        }
        while (right > left && Character.isWhitespace(text.charAt(right - 1))) {
            right--;
        }
        if (left == right) {
            return escape(text);
        }
        String value = text.substring(left, right);
        String inline;
        if (flags == CODE) {
            String fence = fence(value, 1);
            String separator = value.startsWith("`") || value.endsWith("`") ? " " : "";
            inline = fence + separator + value.replace('\n', ' ') + separator + fence;
        } else {
            String marker = flags == (BOLD | ITALIC) ? "***" : flags == BOLD ? "**" : "*";
            inline = marker + escape(value) + marker;
        }
        return escape(text.substring(0, left)) + inline + escape(text.substring(right));
    }

    static boolean codeBlock(WordFormattingStyles.Paragraph styles) {
        return !styles.spans.isEmpty() && styles.spans.stream().allMatch(span -> format(span.values, false) == CODE);
    }

    static String fence(String text, int minimum) {
        Matcher runs = TICKS.matcher(text);
        int length = minimum;
        while (runs.find()) {
            length = Math.max(length, runs.group().length() + 1);
        }
        StringBuilder delimiter = new StringBuilder(length);
        for (int index = 0; index < length; index++) {
            delimiter.append('`');
        }
        return delimiter.toString();
    }

    private static String escape(String text) {
        String escaped = MARKUP.matcher(text).replaceAll("\\\\$0");
        Matcher lines = BLOCK_MARKER.matcher(escaped);
        StringBuffer safe = new StringBuffer();
        while (lines.find()) {
            String marker = lines.group();
            int last = marker.length() - 1;
            lines.appendReplacement(safe, Matcher.quoteReplacement(marker.substring(0, last) + "\\" + marker.charAt(last)));
        }
        lines.appendTail(safe);
        return safe.toString().replace("\t", " ").replace("\n", "  \n");
    }

    private static String webLink(String target) {
        try {
            URI uri = URI.create(target);
            boolean web = "http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme());
            return web && uri.getHost() != null && uri.getUserInfo() == null ? uri.toASCIIString() : null;
        } catch (IllegalArgumentException failure) {
            return null;
        }
    }
}
